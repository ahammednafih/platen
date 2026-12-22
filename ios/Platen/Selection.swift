import SwiftUI

struct SelectionBar: View {
    @Environment(AppModel.self) private var model
    let onExport: (String) -> Void
    @State private var splitting = false
    @ScaledMetric(relativeTo: .title3) private var side: CGFloat = 44

    var body: some View {
        let chosen = model.chosen
        let pages = model.session?.pages ?? []
        let ready = !chosen.isEmpty && model.busy == nil
        VStack(spacing: 8) {
            HStack {
                Text(chosen.isEmpty ? "Tap pages to select" : "\(chosen.count) selected").font(.headline)
                Spacer()
                Button(chosen.count == pages.count ? "None" : "All") {
                    model.selection = chosen.count == pages.count ? [] : Set(pages.map(\.file))
                }
                Button("Done") { model.selection = nil }.fontWeight(.semibold)
            }
            HStack(spacing: 4) {
                tool("Rotate left", "rotate.left", ready) { model.change(.apply(edit: .rotateLeft)) }
                tool("Rotate right", "rotate.right", ready) { model.change(.apply(edit: .rotateRight)) }
                tool("Auto clean", "wand.and.stars", ready) { model.change(.apply(edit: .cleanup)) }
                tool("Print selected", "printer", ready) { model.printScan(pages: model.chosenRange) }
                tool("Export selected", "square.and.arrow.down", ready) { onExport(model.chosenRange) }
                Menu {
                    Button("Straighten", systemImage: "level") { model.change(.apply(edit: .straighten)) }
                    Button("Split…", systemImage: "rectangle.split.2x1") { splitting = true }
                    Button("Fill torn edges", systemImage: "square.dashed") { model.change(.fill) }
                    Button("Remove specks", systemImage: "sparkles") { model.change(.apply(edit: .despeckle(dpi: 300))) }
                    Section("A4 sheet") {
                        if chosen.count == 2 { Button("ID card…", systemImage: "person.text.rectangle") { model.layOut(.card) } }
                        if chosen.count == 1 { Button("Photo sheet…", systemImage: "square.grid.3x3") { model.layOut(.photo) } }
                        if chosen.count <= 16 { Button("Combine on A4…", systemImage: "rectangle.grid.1x2") { model.layOut(.pages) } }
                    }
                    Button("Gray", systemImage: "circle.lefthalf.filled") { model.change(.apply(edit: .gray)) }
                    Button("Black and white", systemImage: "circle.righthalf.filled") { model.change(.apply(edit: .blackWhite)) }
                    if chosen.contains(where: { pages[$0].color != nil }) {
                        Button("Back to colour", systemImage: "paintpalette") { model.change(.apply(edit: .colour)) }
                    }
                } label: {
                    Image(systemName: "ellipsis").font(.title3).frame(width: side, height: side)
                }
                .buttonStyle(.plain)
                .disabled(!ready)
                .accessibilityLabel("More for the selected pages")
                tool("Delete selected", "trash", ready) { model.change(.delete) }.tint(.red)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .glassEffect(.regular, in: .rect(cornerRadius: 28))
        .padding(.horizontal, 12)
        .sheet(isPresented: $splitting) {
            if let first = chosen.first {
                NavigationStack { SplitView(page: pages[first], indices: chosen) { splitting = false } }
            }
        }
    }

    private func tool(_ label: String, _ icon: String, _ enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: icon).font(.title3).frame(width: side, height: side) }
            .buttonStyle(.plain)
            .foregroundStyle(enabled ? Color.primary : Color.secondary.opacity(0.5))
            .disabled(!enabled)
            .accessibilityLabel(label)
    }
}

struct SplitView: View {
    @Environment(AppModel.self) private var model
    let page: Page
    let indices: [Int]
    let done: () -> Void
    @State private var vertical = true
    @State private var cut = 0.5

    var body: some View {
        Form {
            Section {
                Picker("Split direction", selection: $vertical) {
                    Text("Left and right").tag(true)
                    Text("Top and bottom").tag(false)
                }
                .pickerStyle(.segmented)
                FileImage(path: page.path, width: 1000)
                    .aspectRatio(CGFloat(page.w) / CGFloat(max(page.h, 1)), contentMode: .fit)
                    .overlay {
                        GeometryReader { geo in
                            Rectangle().fill(Color.accentColor)
                                .frame(width: vertical ? 3 : geo.size.width, height: vertical ? geo.size.height : 3)
                                .position(x: vertical ? geo.size.width * cut : geo.size.width / 2, y: vertical ? geo.size.height / 2 : geo.size.height * cut)
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: 380)
            }
            Section("Split at \(Int((cut * 100).rounded()))%") {
                Slider(value: $cut, in: 0.05...0.95, step: 0.01) { Text("Split position") }
                    .accessibilityValue("\(Int((cut * 100).rounded())) percent")
            }
        }
        .navigationTitle(indices.count == 1 ? "Split page \(indices[0] + 1)" : "Split \(indices.count) pages")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button("Split") {
                    model.change(.split(vertical: vertical, at: Float(cut)), indices)
                    done()
                }
            }
        }
    }
}

struct PerspectiveView: View {
    @Environment(AppModel.self) private var model
    let page: Page
    let index: Int
    let done: () -> Void
    @State private var corners = Self.whole
    private static let whole = [CGPoint(x: 0, y: 0), CGPoint(x: 1, y: 0), CGPoint(x: 1, y: 1), CGPoint(x: 0, y: 1)]
    private static let names = ["Top left", "Top right", "Bottom right", "Bottom left"]

    var body: some View {
        VStack(spacing: 16) {
            Text("Drag each handle to a corner of the document.").font(.subheadline).foregroundStyle(.secondary)
            FileImage(path: page.path, width: 1400)
                .aspectRatio(CGFloat(page.w) / CGFloat(max(page.h, 1)), contentMode: .fit)
                .overlay { GeometryReader { geo in handles(geo.size) } }
                .coordinateSpace(.named("page"))
                .padding(24)
            Spacer(minLength: 0)
            Button("Reset") { corners = Self.whole }.disabled(corners == Self.whole)
        }
        .padding(.vertical, 16)
        .navigationTitle("Correct perspective")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button("Apply") {
                    let p = corners.map { Point(x: Float($0.x), y: Float($0.y)) }
                    model.edit(index, .perspective(topLeft: p[0], topRight: p[1], bottomRight: p[2], bottomLeft: p[3]))
                    done()
                }
                .disabled(corners == Self.whole)
            }
        }
    }

    private func handles(_ size: CGSize) -> some View {
        ZStack {
            Path { p in
                p.addLines(corners.map { CGPoint(x: $0.x * size.width, y: $0.y * size.height) })
                p.closeSubpath()
            }
            .fill(Color.accentColor.opacity(0.18))
            .stroke(Color.accentColor, lineWidth: 2)
            ForEach(0..<4, id: \.self) { i in
                Circle().fill(Color.accentColor).frame(width: 22, height: 22)
                    .frame(width: 48, height: 48).contentShape(.circle)
                    .position(x: corners[i].x * size.width, y: corners[i].y * size.height)
                    .gesture(DragGesture(minimumDistance: 0, coordinateSpace: .named("page")).onChanged { g in
                        move(i, to: CGPoint(x: g.location.x / size.width, y: g.location.y / size.height))
                    })
                    .accessibilityElement()
                    .accessibilityLabel("\(Self.names[i]) corner")
                    .accessibilityValue("\(Int(corners[i].x * 100)) percent across, \(Int(corners[i].y * 100)) percent down")
                    .accessibilityActions {
                        Button("Move left") { nudge(i, -0.02, 0) }
                        Button("Move right") { nudge(i, 0.02, 0) }
                        Button("Move up") { nudge(i, 0, -0.02) }
                        Button("Move down") { nudge(i, 0, 0.02) }
                    }
            }
        }
    }

    private func nudge(_ i: Int, _ dx: CGFloat, _ dy: CGFloat) {
        move(i, to: CGPoint(x: corners[i].x + dx, y: corners[i].y + dy))
    }

    private func move(_ i: Int, to p: CGPoint) {
        corners[i] = CGPoint(x: min(max(p.x, 0), 1), y: min(max(p.y, 0), 1))
    }
}
