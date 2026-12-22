import SwiftUI

struct ReviewView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var flags: [PageFlag]?
    @State private var picked: Set<UInt32> = []

    var body: some View {
        let pages = model.session?.pages ?? []
        NavigationStack {
            ScrollView {
                if let flags, !flags.isEmpty {
                    Text("Tap the pages you want to remove. You can undo the whole change.")
                        .font(.subheadline).foregroundStyle(.secondary).padding(.horizontal, 20)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 140), spacing: 20)], spacing: 20) {
                        ForEach(flags.filter { Int($0.index) < pages.count }, id: \.index) { f in
                            let on = picked.contains(f.index)
                            Button {
                                if on { picked.remove(f.index) } else { picked.insert(f.index) }
                            } label: {
                                VStack(spacing: 6) {
                                    Paper { FileImage(path: pages[Int(f.index)].path, width: 420) }
                                        .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color.accentColor, lineWidth: on ? 3 : 0).padding(-4))
                                    Label("Page \(f.index + 1)", systemImage: on ? "checkmark.circle.fill" : "circle").font(.headline)
                                    Text(f.sameAs.map { "Looks like page \($0 + 1)" } ?? "Possibly blank").font(.caption).foregroundStyle(.secondary)
                                }
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(on ? .isSelected : [])
                        }
                    }
                    .padding(20)
                }
            }
            .overlay {
                if flags == nil { ProgressView("Checking all pages…") }
                if flags?.isEmpty == true { ContentUnavailableView("No likely blanks or duplicates found", systemImage: "checkmark.circle") }
            }
            .navigationTitle("Review pages")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() } }
                if flags?.isEmpty == false {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Remove \(picked.count)") {
                            model.change(.delete, picked.map(Int.init).sorted())
                            dismiss()
                        }
                        .disabled(picked.isEmpty)
                    }
                }
            }
            .task {
                let platen = model.platen
                do { flags = try await off { try platen.reviewPages() } } catch {
                    model.say(error.text)
                    dismiss()
                }
            }
        }
    }
}

struct ExtractView: View {
    @Environment(AppModel.self) private var model
    let page: Page
    let index: Int
    let done: () -> Void
    @State private var boxes: [CropRect]?
    @State private var active = 0

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(boxes?.isEmpty == true ? "No clear edges found. Add a box for each item." : "Each box becomes its own page in place of this one. Undo restores the full scan.")
                    .font(.subheadline).foregroundStyle(.secondary)
                if let boxes {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack {
                            ForEach(boxes.indices, id: \.self) { i in
                                Button("Item \(i + 1)") { active = i }
                                    .tint(active == i ? .accentColor : .secondary)
                                    .accessibilityAddTraits(active == i ? .isSelected : [])
                            }
                            Button("Add box", systemImage: "plus") {
                                self.boxes?.append(CropRect(l: 0.2, t: 0.2, r: 0.8, b: 0.5))
                                active = boxes.count
                            }
                            .disabled(boxes.count >= 32)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }
                }
                ZStack {
                    FileImage(path: page.path, width: 1200)
                    if let boxes {
                        GeometryReader { geo in
                            ForEach(boxes.indices.filter { $0 != active }, id: \.self) { i in
                                let b = boxes[i]
                                Text("\(i + 1)").font(.headline).foregroundStyle(.white)
                                    .frame(width: (b.r - b.l) * geo.size.width, height: (b.b - b.t) * geo.size.height)
                                    .background(Color.accentColor.opacity(0.35))
                                    .border(Color.accentColor, width: 2)
                                    .offset(x: b.l * geo.size.width, y: b.t * geo.size.height)
                            }
                        }
                        if boxes.indices.contains(active) {
                            CropOverlay(rect: Binding(get: { self.boxes?[active] ?? CropRect() }, set: { self.boxes?[active] = $0 }))
                        }
                    } else {
                        ProgressView()
                    }
                }
                .aspectRatio(CGFloat(page.w) / CGFloat(max(page.h, 1)), contentMode: .fit)
                if let boxes, boxes.indices.contains(active) {
                    Button("Remove item \(active + 1)", systemImage: "trash", role: .destructive) {
                        self.boxes?.remove(at: active)
                        active = max(0, active - 1)
                    }
                }
            }
            .padding(16)
        }
        .navigationTitle("Extract items")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button("Extract \(boxes?.count ?? 0)") {
                    let items = (boxes ?? []).map { Bounds(x: Float($0.l), y: Float($0.t), w: Float($0.r - $0.l), h: Float($0.b - $0.t)) }
                    model.change(.extract(items: items), [index])
                    done()
                }
                .disabled(boxes?.isEmpty != false)
            }
        }
        .task {
            let (platen, path) = (model.platen, page.path)
            let found = (try? await off { try platen.detectItems(path: path) }) ?? []
            boxes = found.map { CropRect(l: CGFloat($0.x), t: CGFloat($0.y), r: CGFloat($0.x + $0.w), b: CGFloat($0.y + $0.h)) }
        }
    }
}
