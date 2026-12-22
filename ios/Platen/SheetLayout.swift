import SwiftUI

struct SheetRequest: Identifiable {
    let id = UUID()
    let format: SheetFormat
    var pages: [Page] = []
    var at: Int?
    var color = true
    var canAdd = true

    var title: String {
        switch format {
        case .card: "ID card"
        case .photo: "Photo sheet"
        case .pages: "Combine pages"
        }
    }

    var fileName: String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd HH.mm.ss"
        return "\(format == .pages ? "Combined pages" : title) \(f.string(from: Date()))"
    }
}

private struct Source: Identifiable {
    let id = UUID()
    var item: SheetItem
    let w: UInt32
    let h: UInt32
    var hint: String?
}

struct SheetLayoutView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let request: SheetRequest
    @State private var sources: [Source] = []
    @State private var columns = 2
    @State private var sets = 1
    @State private var gap = 8
    @State private var margin = 10
    @State private var center = true
    @State private var marks = false
    @State private var width = 35
    @State private var height = 45
    @State private var preview: UIImage?
    @State private var warning: String?
    @State private var updating = false
    @State private var busy: String?
    @State private var error: String?
    @State private var cropping: Int?

    private var card: Bool { request.format == .card }
    private var ready: Bool { card ? sources.count == 2 : !sources.isEmpty && sources.count == request.pages.count }
    private var blocked: Bool { busy != nil || !ready || updating || preview == nil }

    var body: some View {
        NavigationStack {
            Form {
                Section { canvas.frame(maxWidth: .infinity) }.listRowBackground(Color.clear)
                if let error { Section { Text(error).foregroundStyle(.red).onAppear { announce(error) } } }
                if !sources.isEmpty { Section(card ? "Sides" : "Pages") { ForEach(sources.indices, id: \.self) { row($0) } } }
                if ready { options }
            }
            .navigationTitle(request.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.disabled(busy != nil) }
                if ready {
                    ToolbarItem(placement: .confirmationAction) {
                        Menu("Use sheet") {
                            if request.canAdd { Button("Add to scan", systemImage: "doc.badge.plus") { add() } }
                            Button("Save PDF", systemImage: "square.and.arrow.down") { pdf { url in model.saveFile(url, into: nil) } }
                            Button("Open in Print", systemImage: "printer") { pdf { model.openInPrint([$0], actualSize: true) } }
                        }
                        .disabled(blocked)
                    }
                }
            }
            .navigationDestination(isPresented: Binding(get: { cropping != nil }, set: { if !$0 { cropping = nil } })) {
                if let i = cropping, sources.indices.contains(i) {
                    SourceCrop(source: sources[i], title: "Crop \(name(i).lowercased())") { crop in
                        sources[i].item.crop = crop
                        sources[i].hint = nil
                        cropping = nil
                    }
                }
            }
        }
        .interactiveDismissDisabled()
        .task { await prepare() }
        .task(id: key) { await refresh() }
        .onDisappear { if card { model.platen.copyReset() } }
    }

    @ViewBuilder
    private var canvas: some View {
        if let busy {
            BusyPill(label: "\(busy)…") {
                if busy.hasPrefix("Scanning") {
                    Button("Stop") {
                        let platen = model.platen
                        Task.detached { _ = try? platen.stopJob() }
                    }
                    .fontWeight(.semibold)
                }
            }
            .padding(.vertical, 40)
        } else if card, !ready {
            VStack(spacing: 16) {
                SheetGlyph(kind: .idCard, width: 72)
                Text("\(sources.isEmpty ? "Place the card face down." : "Turn the card over.") Centre it in the 90 × 60 mm area at the marked corner of the glass, long edge across.")
                    .multilineTextAlignment(.center)
                Button("Scan \(name(sources.count).lowercased())") { scan(sources.count) }
                    .prominent().controlSize(.large).disabled(model.device == nil)
                if model.device == nil { Text("Waiting for a scanner.").font(.footnote).foregroundStyle(.secondary) }
            }
            .padding(.vertical, 12)
        } else if let warning {
            Text(warning).foregroundStyle(.orange).multilineTextAlignment(.center).padding(.vertical, 40).onAppear { announce(warning) }
        } else if let preview {
            Paper { Image(uiImage: preview).resizable().aspectRatio(contentMode: .fit) }
                .frame(maxHeight: 380)
                .aspectRatio(210 / 297, contentMode: .fit)
                .opacity(updating ? 0.6 : 1)
                .accessibilityLabel("Final A4 sheet")
        } else if error == nil {
            ProgressView().padding(.vertical, 40)
        }
    }

    private func row(_ i: Int) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                FileImage(path: sources[i].item.path, width: 160).frame(width: 52, height: 52)
                Text(name(i)).font(.headline)
                Spacer(minLength: 0)
                Button("Crop \(name(i))", systemImage: "crop") { cropping = i }
                Button("Rotate \(name(i))", systemImage: "rotate.right") { sources[i].item.turns = (sources[i].item.turns + 1) % 4 }
                if card { Button("Retake \(name(i))", systemImage: "arrow.clockwise") { scan(i) }.disabled(model.device == nil) }
            }
            .labelStyle(.iconOnly)
            .buttonStyle(.borderless)
            .font(.title3)
            .disabled(busy != nil)
            if card {
                Text("Angle \(sources[i].item.angle.formatted(.number.precision(.fractionLength(1))))°").font(.subheadline)
                Slider(value: $sources[i].item.angle, in: -15...15, step: 0.1) { Text("\(name(i)) angle") }
            }
            if let hint = sources[i].hint { Text(hint).font(.footnote).foregroundStyle(.orange) }
        }
    }

    @ViewBuilder
    private var options: some View {
        Section {
            if card {
                Picker("Card arrangement", selection: $columns) {
                    Text("Side by side").tag(2)
                    Text("Stacked").tag(1)
                }
                .pickerStyle(.segmented)
                Button("Swap sides", systemImage: "arrow.left.arrow.right") { sources.reverse() }.disabled(busy != nil)
            } else {
                Stepper("Columns: \(columns)", value: $columns, in: 1...8)
            }
            if request.format == .photo {
                Stepper("Photo width: \(width) mm", value: $width, in: 5...202)
                Stepper("Photo height: \(height) mm", value: $height, in: 5...289)
            }
            Stepper("\(card ? "Pairs" : "Sets") per sheet: \(sets)", value: $sets, in: 1...32)
            Stepper("Gap: \(gap) mm", value: $gap, in: 0...40)
            Stepper("Minimum margin: \(margin) mm", value: $margin, in: 4...60)
            Picker("Vertical alignment", selection: $center) {
                Text("Top").tag(false)
                Text("Centre").tag(true)
            }
            Toggle("Cut marks", isOn: $marks)
        } header: {
            Text("A4 sheet")
        } footer: {
            if card { Text("Each side fits within 85.6 × 54 mm. Check the edges before printing.") }
            if request.format == .photo { Text("Photos are cropped from the centre to fill each frame.") }
        }
    }

    private func name(_ i: Int) -> String { card ? (i == 0 ? "Front" : "Back") : "Page \(i + 1)" }

    private var layout: SheetLayout {
        SheetLayout(format: request.format, items: sources.map(\.item), columns: UInt32(columns), repeat: UInt32(sets), gap: Float(gap),
                    margin: Float(margin), center: center, marks: marks, width: Float(width), height: Float(height))
    }

    private var key: String { ready ? "\(layout)" : "" }

    private func prepare() async {
        guard sources.isEmpty else { return }
        if request.format == .photo { (columns, sets, marks, gap) = (4, 8, true, 5) }
        guard !request.pages.isEmpty else { return }
        busy = "Preparing pages"
        defer { busy = nil }
        do {
            var out: [Source] = []
            for p in request.pages { out.append(try await source(p.path, w: p.w, h: p.h, dpi: p.dpi)) }
            sources = out
        } catch { self.error = error.text }
    }

    private func source(_ path: String, w: UInt32 = 0, h: UInt32 = 0, dpi: UInt32) async throws -> Source {
        guard card else { return Source(item: SheetItem(path: path, crop: Bounds(x: 0, y: 0, w: 1, h: 1), turns: 0, angle: 0), w: w, h: h) }
        let platen = model.platen
        let side = try await off { try platen.cardSide(path: path, dpi: dpi) }
        return Source(item: side.item, w: side.w, h: side.h, hint: side.hint)
    }

    private func scan(_ i: Int) {
        run("Scanning \(name(i).lowercased())") {
            let (platen, color) = (model.platen, request.color)
            let path = try await off { try platen.copyScan(area: .size(size: .card), color: color) }
            let side = try await source(path, dpi: 300)
            if i < sources.count { sources[i] = side } else { sources.append(side) }
        }
    }

    private func refresh() async {
        guard ready else { return }
        updating = true
        try? await Task.sleep(for: .milliseconds(200))
        guard !Task.isCancelled else { return }
        let (platen, layout) = (model.platen, layout)
        do {
            let data = try await off { try platen.sheetPreview(sheet: layout) }
            guard !Task.isCancelled else { return }
            (preview, warning) = (UIImage(data: data), nil)
        } catch {
            guard !Task.isCancelled else { return }
            (preview, warning) = (nil, error.text)
        }
        updating = false
    }

    private func add() {
        run("Preparing sheet") {
            let (platen, layout, at) = (model.platen, layout, request.at)
            model.sheetAdded(try await off { try platen.addSheet(sheet: layout, at: at.map(UInt32.init)) })
            dismiss()
        }
    }

    private func pdf(_ then: @escaping (URL) -> Void) {
        run("Preparing sheet") {
            let (platen, layout, name) = (model.platen, layout, request.fileName)
            let path = try await off { try platen.sheetPdf(sheet: layout, name: name) }
            dismiss()
            then(URL(fileURLWithPath: path))
        }
    }

    private func run(_ label: String, _ block: @escaping () async throws -> Void) {
        busy = label
        error = nil
        Task {
            do { try await block() } catch { if error.text != "stopped" { self.error = error.text } }
            busy = nil
        }
    }
}

private struct SourceCrop: View {
    let source: Source
    let title: String
    let done: (Bounds) -> Void
    @State private var rect: CropRect

    init(source: Source, title: String, done: @escaping (Bounds) -> Void) {
        (self.source, self.title, self.done) = (source, title, done)
        let c = source.item.crop
        _rect = State(initialValue: CropRect(l: CGFloat(c.x), t: CGFloat(c.y), r: CGFloat(c.x + c.w), b: CGFloat(c.y + c.h)))
    }

    var body: some View {
        ScrollView {
            ZStack {
                FileImage(path: source.item.path, width: 1200).rotationEffect(.degrees(Double(source.item.angle)))
                CropOverlay(rect: $rect)
            }
            .aspectRatio(CGFloat(source.w) / CGFloat(max(source.h, 1)), contentMode: .fit)
            .clipped()
            .padding(16)
        }
        .navigationTitle(title)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) { Button("Reset") { rect = CropRect() }.disabled(rect.whole) }
            ToolbarItem(placement: .confirmationAction) {
                Button("Apply") { done(Bounds(x: Float(rect.l), y: Float(rect.t), w: Float(rect.r - rect.l), h: Float(rect.b - rect.t))) }
            }
        }
    }
}
