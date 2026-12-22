import SwiftUI

private enum MarkTool: String, CaseIterable, Identifiable {
    case text = "Text", date = "Date", signature = "Sign", highlight = "Highlight", redact = "Redact"
    var id: String { rawValue }
    var typed: Bool { self == .text || self == .date }
}

private struct Drawn: Identifiable {
    let id = UUID()
    let tool: MarkTool
    /// Fractions of the page.
    let area: CGRect
    var image: UIImage?

    var mark: Mark? {
        let a = Bounds(x: Float(area.minX), y: Float(area.minY), w: Float(area.width), h: Float(area.height))
        switch tool {
        case .redact: return .redact(area: a)
        case .highlight: return .highlight(area: a)
        default: return image?.pngData().map { .ink(area: a, png: $0) }
        }
    }
}

struct MarkupView: View {
    @Environment(AppModel.self) private var model
    let page: Page
    let index: Int
    let done: () -> Void
    @State private var tool = MarkTool.text
    @State private var text = ""
    @State private var points = 14
    @State private var marks: [Drawn] = []
    @State private var stroke: [CGPoint] = []
    @State private var note: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Picker("Markup tool", selection: $tool) { ForEach(MarkTool.allCases) { Text($0.rawValue).tag($0) } }
                    .pickerStyle(.segmented)
                if tool == .text {
                    TextField("Text to add", text: $text).textFieldStyle(.roundedBorder)
                }
                if tool.typed { Stepper("Size: \(points) pt", value: $points, in: 6...96) }
                Text(note ?? hint).font(.footnote).foregroundStyle(note == nil ? Color.secondary : Color.red)
                FileImage(path: page.path, width: 1400)
                    .aspectRatio(CGFloat(page.w) / CGFloat(max(page.h, 1)), contentMode: .fit)
                    .overlay { GeometryReader { geo in canvas(geo.size) } }
                    .accessibilityLabel("Page \(index + 1), \(plural(marks.count, "mark"))")
                if tool == .redact || marks.contains(where: { $0.tool == .redact }) {
                    Text("Applied boxes replace pixels in new exports. The draft keeps the original for undo. Earlier exports are unchanged.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            .padding(16)
        }
        .scrollDismissesKeyboard(.immediately)
        .navigationTitle("Mark up")
        .navigationBarTitleDisplayMode(.inline)
        .interactiveDismissDisabled(!marks.isEmpty)
        .onChange(of: tool) { note = nil }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button("Undo mark", systemImage: "arrow.uturn.backward") { _ = marks.popLast() }.disabled(marks.isEmpty)
            }
            ToolbarItem(placement: .confirmationAction) {
                Button("Apply") {
                    model.mark(index, page, marks.compactMap(\.mark))
                    done()
                }
                .disabled(marks.isEmpty)
            }
        }
    }

    private var hint: String {
        switch tool {
        case .text: "Tap the page to place the text."
        case .date: "Tap the page to place \(today)."
        case .signature: "Draw your signature on the page."
        case .highlight, .redact: "Drag a box over the area."
        }
    }

    private var today: String { Date().formatted(date: .numeric, time: .omitted) }

    private func canvas(_ size: CGSize) -> some View {
        Canvas { ctx, _ in
            for m in marks {
                let r = CGRect(x: m.area.minX * size.width, y: m.area.minY * size.height, width: m.area.width * size.width, height: m.area.height * size.height)
                if let image = m.image { ctx.draw(Image(uiImage: image), in: r) } else { ctx.fill(Path(r), with: .color(shade(m.tool))) }
            }
            guard stroke.count > 1 else { return }
            if tool == .signature {
                var p = Path()
                p.addLines(stroke)
                ctx.stroke(p, with: .color(Color(uiColor: ink)), style: StrokeStyle(lineWidth: pen * size.width, lineCap: .round, lineJoin: .round))
            } else if !tool.typed {
                ctx.fill(Path(box(stroke)), with: .color(shade(tool)))
            }
        }
        .contentShape(.rect)
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { g in
                    note = nil
                    let p = CGPoint(x: min(max(g.location.x, 0), size.width), y: min(max(g.location.y, 0), size.height))
                    if stroke.isEmpty || tool == .signature { stroke.append(p) } else { stroke = [stroke[0], p] }
                }
                .onEnded { _ in finish(size) }
        )
    }

    private func shade(_ t: MarkTool) -> Color { t == .redact ? .black : Color(red: 1, green: 210 / 255, blue: 0).opacity(0.38) }
    private var ink: UIColor { UIColor(red: 23 / 255, green: 53 / 255, blue: 113 / 255, alpha: 1) }
    /// Pen width as a fraction of the page's width.
    private var pen: CGFloat { CGFloat(page.dpi) / 55 / CGFloat(page.w) }

    private func box(_ p: [CGPoint]) -> CGRect {
        CGRect(x: min(p[0].x, p[1].x), y: min(p[0].y, p[1].y), width: abs(p[0].x - p[1].x), height: abs(p[0].y - p[1].y))
    }

    private func finish(_ size: CGSize) {
        defer { stroke = [] }
        guard let first = stroke.first else { return }
        let unit = { (r: CGRect) in CGRect(x: r.minX / size.width, y: r.minY / size.height, width: r.width / size.width, height: r.height / size.height) }
        if tool.typed {
            let words = tool == .date ? today : text.trimmingCharacters(in: .whitespaces)
            guard !words.isEmpty else { return note = "Enter text first." }
            place(words, at: unit(CGRect(origin: first, size: .zero)).origin)
        } else if tool == .signature {
            guard stroke.count > 1 else { return }
            sign(stroke, size)
        } else {
            guard stroke.count == 2, box(stroke).width > 2, box(stroke).height > 2 else { return note = "Drag a box over the area." }
            marks.append(Drawn(tool: tool, area: unit(box(stroke))))
        }
    }

    private func place(_ words: String, at p: CGPoint) {
        let px = CGFloat(points) * CGFloat(page.dpi) / 72
        let full = (words as NSString).size(withAttributes: [.font: UIFont.systemFont(ofSize: px)])
        let k = min(1, 2000 / max(full.width, full.height))
        let attrs: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: px * k), .foregroundColor: UIColor(white: 0.07, alpha: 1)]
        let image = patch(CGSize(width: full.width * k, height: full.height * k)) { _ in (words as NSString).draw(at: .zero, withAttributes: attrs) }
        marks.append(Drawn(tool: tool, area: CGRect(x: p.x, y: p.y, width: full.width / CGFloat(page.w), height: full.height / CGFloat(page.h)), image: image))
    }

    private func sign(_ points: [CGPoint], _ size: CGSize) {
        let line = pen * size.width
        let xs = points.map(\.x), ys = points.map(\.y)
        let r = CGRect(x: xs.min()!, y: ys.min()!, width: xs.max()! - xs.min()!, height: ys.max()! - ys.min()!).insetBy(dx: -line, dy: -line)
        let k = min(CGFloat(page.w) / size.width, 2000 / max(r.width, r.height))
        let image = patch(CGSize(width: r.width * k, height: r.height * k)) { ctx in
            ctx.scaleBy(x: k, y: k)
            ctx.translateBy(x: -r.minX, y: -r.minY)
            ctx.setStrokeColor(ink.cgColor)
            ctx.setLineWidth(line)
            ctx.setLineCap(.round)
            ctx.setLineJoin(.round)
            ctx.addLines(between: points)
            ctx.strokePath()
        }
        marks.append(Drawn(tool: .signature, area: CGRect(x: r.minX / size.width, y: r.minY / size.height, width: r.width / size.width, height: r.height / size.height), image: image))
    }

    private func patch(_ size: CGSize, _ draw: (CGContext) -> Void) -> UIImage {
        let f = UIGraphicsImageRendererFormat()
        f.scale = 1
        f.opaque = false
        return UIGraphicsImageRenderer(size: CGSize(width: max(1, size.width.rounded(.up)), height: max(1, size.height.rounded(.up))), format: f).image { draw($0.cgContext) }
    }
}
