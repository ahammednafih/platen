import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

private enum Tone: String, CaseIterable, Identifiable {
    case colour = "Colour", gray = "Gray", clean = "B&W"
    var id: String { rawValue }
}

private struct SrcPage: Hashable {
    let file: URL
    let index: Int
}

private struct Backs {
    let job: PrintJob
    let count: Int
    let base: String?
}

private struct Recovery {
    let job: PrintJob
    let label: String
    let count: Int
    let accepted: Int
    let base: String?
}

private final class Accepted: PrintProgress, @unchecked Sendable {
    private let lock = NSLock()
    private var sheets: Int
    private let report: @Sendable (Int, Int) -> Void

    init(from skip: Int, _ report: @escaping @Sendable (Int, Int) -> Void) {
        sheets = skip
        self.report = report
    }

    var count: Int { lock.withLock { sheets } }

    func progress(done: UInt32, total: UInt32) {
        lock.withLock { sheets = Int(done) }
        report(Int(done), Int(total))
    }
}

struct PrintTab: View {
    @Environment(AppModel.self) private var model
    @State private var pages: [SrcPage] = []
    @State private var sel: [Bool] = []
    @State private var ranges = ""
    @State private var nup = 1
    @State private var scaleMode = ScaleMode.fit
    @State private var sized: URL?
    @State private var percent = 100
    @State private var reverse = false
    @State private var copies = 1
    @State private var collate = true
    @State private var tone = Tone.colour
    @State private var media = "iso_a4_210x297mm"
    @State private var quality = Quality.normal
    @State private var mediaType: String?
    @State private var borderless = false
    @State private var twoSided = false
    @State private var cropping: URL?
    @State private var viewing: Int?
    @State private var viewingSheet: Int?
    @State private var plan: Plan?
    @State private var sheets: [UIImage?] = []
    @State private var busy: String?
    @State private var backs: Backs?
    @State private var recovery: Recovery?
    @State private var resumeAt = 1
    @State private var planning = false
    @State private var planError: String?
    @State private var defaultsFor: String?
    @State private var log: String?
    @State private var picking = false
    @State private var photos: [PhotosPickerItem] = []
    @State private var pickingPhotos = false

    private var files: [URL] { model.printFiles }

    var body: some View {
        Group {
            if files.isEmpty { empty } else { form }
        }
        .fileImporter(isPresented: $picking, allowedContentTypes: [.pdf, .jpeg, .png, .heic], allowsMultipleSelection: true) { result in
            guard case let .success(urls) = result, !urls.isEmpty else { return }
            let existing = files
            model.work("Opening", { try urls.map(Storage.incoming) }) { model.printFiles = existing + $0 }
        }
        .photosPicker(isPresented: $pickingPhotos, selection: $photos, maxSelectionCount: 20, matching: .images)
        .onChange(of: photos) { loadPhotos() }
        .task(id: "\(model.current ?? "") \(model.printCaps != nil)") { await applyDefaults() }
        .onChange(of: busy != nil || backs != nil || recovery != nil) { _, locked in model.printLocked = locked }
        .onChange(of: files, initial: true) { matchScale() }
        .task(id: files) { await loadPages() }
        .task(id: planKey) { await updatePlan() }
        .fullScreenCover(item: Binding(get: { viewing.map(Slot.init) }, set: { viewing = $0?.index })) { slot in
            PageViewer(sources: pages.map { PageSource(path: $0.file.path, page: $0.index) }, start: slot.index)
        }
        .fullScreenCover(item: Binding(get: { viewingSheet.map(Slot.init) }, set: { viewingSheet = $0?.index })) { slot in
            let j = job()
            let platen = model.platen
            SheetsViewer(count: plan?.order.count ?? 0, start: slot.index) { i in
                let data = try? await off { try platen.printPreview(job: j, slot: UInt32(i), dpi: 120) }
                return data.flatMap(UIImage.init(data:))
            }
        }
        .sheet(item: Binding(get: { cropping.map(CropTarget.init) }, set: { cropping = $0?.url })) { t in
            ImageCropView(file: t.url) { out in model.printFiles = files.map { $0 == t.url ? out : $0 } }
        }
    }

    private var addMenu: some View {
        Menu {
            Button("Files", systemImage: "folder") { picking = true }
            Button("Photos", systemImage: "photo.on.rectangle") { pickingPhotos = true }
        } label: {
            Label("Add more", systemImage: "plus")
        }
    }

    private var empty: some View {
        ScrollView {
            VStack(spacing: 20) {
                LowInkBanner(inks: model.lowInks)
                GlassBed {
                    VStack(spacing: 16) {
                        SheetGlyph(kind: .empty, width: 72)
                        Text("Print PDFs and photos").font(.title2.bold())
                        Text("Pick pages by tapping them, put several on a sheet, or print both sides by hand.")
                            .font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.center)
                        HStack {
                            Button { picking = true } label: { Label("Files", systemImage: "folder").frame(maxWidth: .infinity) }
                            Button { pickingPhotos = true } label: { Label("Photos", systemImage: "photo.on.rectangle").frame(maxWidth: .infinity) }
                        }
                        .prominent()
                        .controlSize(.large)
                    }
                    .padding(28)
                }
            }
            .padding(16)
            .frame(maxWidth: 600)
            .frame(maxWidth: .infinity)
        }
    }

    private var form: some View {
        Form {
            if !model.lowInks.isEmpty {
                Section { LowInkBanner(inks: model.lowInks) }.listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
            }
            Section("Files") {
                ForEach(Array(files.enumerated()), id: \.element) { i, f in
                    HStack(spacing: 12) {
                        Button { view(f) } label: {
                            HStack(spacing: 12) {
                                Paper { FileImage(path: f.path, width: 120, fill: true) }.frame(width: 36, height: 48)
                                Text(f.lastPathComponent).font(.subheadline.weight(.medium)).lineLimit(2)
                                Spacer(minLength: 0)
                            }
                            .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("View \(f.lastPathComponent)")
                        Menu {
                            Button("View", systemImage: "eye") { view(f) }
                            if i > 0 { Button("Move up", systemImage: "arrow.up") { moveFile(i, by: -1) } }
                            if i < files.count - 1 { Button("Move down", systemImage: "arrow.down") { moveFile(i, by: 1) } }
                            if f.pathExtension.lowercased() != "pdf" { Button("Crop", systemImage: "crop") { cropping = f } }
                            Button("Remove", systemImage: "trash", role: .destructive) { model.printFiles.removeAll { $0 == f } }
                        } label: {
                            Image(systemName: "ellipsis.circle").font(.title3).frame(width: 36, height: 44)
                        }
                        .buttonStyle(.borderless)
                        .accessibilityLabel("More for \(f.lastPathComponent)")
                    }
                    .swipeActions { Button("Remove", role: .destructive) { model.printFiles.removeAll { $0 == f } } }
                }
                addMenu
            }
            Section {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(spacing: 14) {
                        ForEach(Array(pages.enumerated()), id: \.offset) { i, p in
                            let on = i < sel.count ? sel[i] : true
                            VStack(spacing: 6) {
                                Paper { FileImage(path: p.file.path, page: p.index, width: 200) }
                                    .frame(width: 84, height: 116)
                                    .opacity(on ? 1 : 0.35)
                                Text("\(i + 1)").font(.callout.weight(.semibold)).foregroundStyle(on ? Color.accentColor : .secondary)
                            }
                            .contentShape(.rect)
                            .onTapGesture {
                                var s = sel
                                if i < s.count { s[i].toggle() }
                                setSel(s)
                            }
                            .onLongPressGesture { viewing = i }
                            .accessibilityAddTraits(.isButton)
                            .accessibilityLabel("Page \(i + 1)")
                            .accessibilityValue(on ? "Will print" : "Left out")
                            .accessibilityAddTraits(on ? .isSelected : [])
                            .accessibilityAction(named: "View") { viewing = i }
                        }
                    }
                    .padding(.vertical, 8)
                }
                .sensoryFeedback(.selection, trigger: sel)
                HStack {
                    Button("All") { setSel(pages.map { _ in true }) }
                    Button("Odd") { setSel(pages.indices.map { $0 % 2 == 0 }) }
                    Button("Even") { setSel(pages.indices.map { $0 % 2 == 1 }) }
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                TextField("Pages, like 1-3, 6", text: $ranges)
                    .keyboardType(.numbersAndPunctuation)
                    .onChange(of: ranges) { if let s = fromRanges(ranges, pages.count), s != sel { sel = s } }
            } header: {
                Text("Pages, \(sel.filter { $0 }.count) of \(pages.count)")
            } footer: {
                Text("Tap to pick, touch and hold to view")
            }
            if let plan {
                Section {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 12) {
                            ForEach(Array(sheets.enumerated()), id: \.offset) { i, img in
                                Button { viewingSheet = i } label: {
                                    VStack(spacing: 6) {
                                        Paper {
                                            if let img { Image(uiImage: img).resizable().aspectRatio(contentMode: .fit) } else { Color.white }
                                        }
                                        .frame(width: 80, height: 113)
                                        Text(caption(i, plan)).font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("View \(caption(i, plan))")
                            }
                        }
                        .padding(.vertical, 6)
                    }
                } header: {
                    Text("\(plural(sheetsOut, "sheet"))\(duplex ? ", both sides" : "")\(copies > 1 ? ", \(copies) copies" : "")")
                } footer: {
                    Text("Tap one to see it bigger")
                }
            }
            Section {
                Picker("Pages per sheet", selection: $nup) {
                    ForEach([1, 2, 4, 6, 9, 16], id: \.self) { Text("\($0)").tag($0) }
                }
                ScaleSection(mode: $scaleMode, percent: $percent, nup: nup)
                Toggle("Reverse order", isOn: $reverse)
                Toggle("Two-sided by hand", isOn: $twoSided).disabled(plan?.sheets == 1)
            } header: {
                Text("Layout")
            } footer: {
                if let note = layoutNote { Text(note).foregroundStyle(wrongPaper ? Color.red : .secondary) }
            }
            Section("Copies and colour") {
                Stepper("Copies: \(copies)", value: $copies, in: 1...maxCopies)
                Toggle("Whole sets (1 2 3, 1 2 3)", isOn: $collate).disabled(copies < 2)
                Picker("Colour", selection: $tone) {
                    ForEach(Tone.allCases) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
            }
            Section("Paper") {
                PaperSection(caps: model.printCaps, media: $media, quality: $quality, mediaType: $mediaType)
                if model.printCaps?.borderless == true { Toggle("Borderless (to the edges of the paper)", isOn: $borderless) }
            }
            if let planError { Section { Text(planError).foregroundStyle(.red) } }
            if let log, recovery == nil, backs == nil { Section { Text(log).foregroundStyle(.secondary).onAppear { announce(log) } } }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom) { printBar.padding(.horizontal, 16).padding(.bottom, 8) }
    }

    @ViewBuilder
    private var printBar: some View {
        if let busy {
            BusyPill(label: "\(busy)…") {
                Button("Stop") {
                    let platen = model.platen
                    Task.detached { _ = try? platen.stopJob() }
                }
                .fontWeight(.semibold)
            }
        } else if let r = recovery {
            card("\(r.label) stopped", "\(log.map { $0 + "\n" } ?? "")\(r.accepted) of \(plural(r.count, "sheet")) accepted so far. Check what came out before resuming. Count from the start of this pass, including all copies.", cancel: { recovery = nil }) {
                Stepper("Resume at sheet \(resumeAt)", value: $resumeAt, in: 1...max(1, r.count))
            } action: {
                Button("Resume") { send(r.job, r.label, count: r.count, skip: resumeAt - 1) }
                    .prominent()
                    .disabled(!online || r.base != model.current)
            }
        } else if let b = backs {
            card("Fronts accepted", "Wait for all sheets to finish. Put the printed stack back in the paper tray, blank side up as the printer feeds it, top edge first.", cancel: { backs = nil }) {
                EmptyView()
            } action: {
                Button("Print backs") { send(b.job, "Printing backs", count: b.count) }
                    .prominent()
                    .disabled(!online || b.base != model.current)
            }
        } else {
            Button {
                guard let plan else { return }
                send(job(duplex ? .odd : .all), duplex ? "Printing fronts" : "Printing", count: (duplex ? (Int(plan.sheets) + 1) / 2 : Int(plan.sheets)) * copies)
            } label: {
                Label(duplex ? "Print fronts" : copies > 1 ? "Print \(copies) copies" : "Print", systemImage: "printer")
                    .font(.headline)
                    .frame(maxWidth: .infinity, minHeight: 36)
            }
            .prominent(glass: true)
            .controlSize(.large)
            .disabled(!online || planning || plan == nil || wrongPaper || !sel.contains(true))
        }
    }

    private func card(_ title: String, _ text: String, cancel: @escaping () -> Void, @ViewBuilder extra: () -> some View, @ViewBuilder action: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.headline)
            Text(text).font(.subheadline).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            extra()
            HStack {
                Button("Cancel", action: cancel)
                Spacer()
                action()
            }
        }
        .padding(16)
        .glassEffect(.regular, in: .rect(cornerRadius: 24))
    }

    private var online: Bool { model.device != nil && !model.offline }
    private var duplex: Bool { twoSided && (plan?.sheets ?? 0) > 1 }
    private var maxCopies: Int { max(1, model.printCaps.map { Int($0.maxCopies) } ?? 99) }
    private var sheetsOut: Int {
        let sides = Int(plan?.sheets ?? 0)
        return (duplex ? (sides + 1) / 2 : sides) * copies
    }

    private var wrongPaper: Bool {
        guard sized != nil, scaleMode == .actual, nup == 1, let (w, h) = paperSize(media) else { return false }
        return w < 209.9 || h < 296.9
    }

    private var layoutNote: String? {
        if wrongPaper { return "This sheet needs A4 or larger at actual size. Choose larger paper or Fit to sheet." }
        if borderless && model.printCaps?.borderless == true { return "Borderless printing enlarges the page and trims its edges." }
        if nup == 1 && scaleMode != .fit { return "At this size, content near the edges may be cut off." }
        if plan?.sheets == 1 { return "Everything fits on one side." }
        return nil
    }

    private func caption(_ i: Int, _ plan: Plan) -> String {
        guard duplex, let side = plan.order[i] else { return "Sheet \(i + 1)" }
        return "Sheet \(side / 2 + 1), \(side % 2 == 0 ? "front" : "back")"
    }

    /// Starts from what was last used on this printer, then keeps to what it offers.
    private func applyDefaults() async {
        guard let caps = model.printCaps else { return }
        if defaultsFor != model.current {
            let (platen, base) = (model.platen, model.current)
            let d = await Task.detached { platen.printDefaults() }.value
            guard !Task.isCancelled, base == model.current else { return }
            defaultsFor = base
            if let d {
                if sized == nil { media = d.media }
                mediaType = d.mediaType
                tone = d.color ? .colour : d.clean ? .clean : .gray
                quality = d.quality
            }
        }
        if !caps.media.contains(media) { media = caps.mediaDefault }
        if let t = mediaType, !caps.mediaTypes.contains(t) { mediaType = nil }
        if !caps.color, tone == .colour { tone = .gray }
        if let first = caps.qualities.first, !caps.qualities.contains(quality) { quality = first }
        copies = min(copies, maxCopies)
    }

    private var planKey: String {
        "\(files)|\(ranges)|\(nup)|\(scaleMode)|\(percent)|\(reverse)|\(tone)|\(media)|\(borderless)"
    }

    private func job(_ subset: Subset = .all) -> PrintJob {
        PrintJob(files: files.map(\.path), ranges: ranges, subset: subset, reverse: reverse, nup: UInt32(nup), scale: nup > 1 ? .fit : scaleMode.scale(percent),
                 collate: collate, clean: tone == .clean,
                 opts: PrintOpts(copies: UInt32(copies), color: tone == .colour, media: media, scaling: "fit", quality: quality, mediaType: mediaType, borderless: borderless && model.printCaps?.borderless == true))
    }

    private func view(_ f: URL) {
        if let i = pages.firstIndex(where: { $0.file == f }) { viewing = i }
    }

    private func moveFile(_ i: Int, by d: Int) {
        var list = files
        list.swapAt(i, i + d)
        model.printFiles = list
    }

    private func setSel(_ s: [Bool]) {
        sel = s
        ranges = s.allSatisfy { $0 } ? "" : toRanges(s)
    }

    private func loadPages() async {
        let platen = model.platen
        let list = files
        let counts = await Task.detached { list.map { (try? platen.pageCount(path: $0.path)).map(Int.init) ?? 1 } }.value
        pages = zip(list, counts).flatMap { f, n in (0..<n).map { SrcPage(file: f, index: $0) } }
        sel = pages.map { _ in true }
        ranges = ""
    }

    /// A finished A4 sheet prints at its real size; other files go back to fitting the paper.
    private func matchScale() {
        let sheet = model.actualSize.flatMap { files.contains($0) ? $0 : nil }
        guard sheet != sized else { return }
        sized = sheet
        scaleMode = sheet == nil ? .fit : .actual
        guard sheet != nil else { return }
        nup = 1
        let a4 = "iso_a4_210x297mm"
        if model.printCaps?.media.contains(a4) != false { media = a4 }
    }

    private func updatePlan() async {
        guard !files.isEmpty else {
            plan = nil
            planError = nil
            planning = false
            sheets = []
            return
        }
        planning = true
        try? await Task.sleep(for: .milliseconds(250))
        if Task.isCancelled { return }
        let j = job()
        let platen = model.platen
        var p: Plan?
        var failed: String?
        do { p = try await off { try platen.printPlan(job: j) } } catch { failed = error.text }
        if Task.isCancelled { return }
        plan = p
        planError = sel.contains(true) ? failed : nil
        planning = false
        let count = min(p?.order.count ?? 0, 8)
        let images = await Task.detached {
            (0..<count).map { i in (try? platen.printPreview(job: j, slot: UInt32(i), dpi: 40)).flatMap(UIImage.init(data:)) }
        }.value
        if !Task.isCancelled { sheets = images }
    }

    private func send(_ j: PrintJob, _ label: String, count: Int, skip: Int = 0) {
        busy = label
        log = nil
        recovery = nil
        backs = nil
        let platen = model.platen
        let base = model.current
        let progress = Accepted(from: skip) { done, total in
            Task { @MainActor in if busy != nil { busy = "\(label) \(done) of \(total)" } }
        }
        Task {
            do {
                let n = try await off { try platen.printFiles(job: j, skip: UInt32(skip), progress: progress) }
                log = "Printer accepted \(plural(Int(n), "job"))."
                model.outcome += 1
                if j.subset == .odd {
                    var back = j
                    back.subset = .even
                    back.reverse.toggle()
                    backs = Backs(job: back, count: count, base: base)
                }
            } catch {
                let stopped = error.text == "stopped"
                log = stopped ? "Stopped sending. The printer may have started some sheets." : error.text
                if !stopped { model.failure += 1 }
                recovery = Recovery(job: j, label: label, count: count, accepted: progress.count, base: base)
                resumeAt = min(count, progress.count + 1)
                if let log { announce(log) }
            }
            busy = nil
        }
    }

    private func loadPhotos() {
        let items = photos
        guard !items.isEmpty else { return }
        photos = []
        let existing = files
        model.busy = "Opening"
        Task {
            var out: [URL] = []
            for (i, item) in items.enumerated() {
                if let data = try? await item.loadTransferable(type: Data.self),
                   let url = try? Storage.incomingImage(data, name: "Photo \(i + 1).jpg") {
                    out.append(url)
                }
            }
            model.busy = nil
            model.printFiles = existing + out
        }
    }
}

private struct CropTarget: Identifiable {
    let url: URL
    var id: URL { url }
}
