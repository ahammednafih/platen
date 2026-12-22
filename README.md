# Platen

Scan, copy and print on a network printer from your Mac, iPhone or Android phone, without the vendor's app.

Platen talks to the printer directly over the standard driverless protocols (AirScan and AirPrint), so
there is nothing to install on the printer side and no account to sign in to. It started as a
replacement for a slow, limited vendor app and grew to cover everything that app did, plus the things
it wouldn't.

![A scan with three pages and the page toolbar](docs/screenshots/scan.png)

| Crop to the paper, a standard size, or a box you draw | Pick pages to print by clicking them |
| --- | --- |
| ![The crop tool](docs/screenshots/crop.png) | ![The print screen](docs/screenshots/print.png) |

> Platen is an independent project. It is not affiliated with, endorsed by, or supported by any
> printer manufacturer.

## What it does

**Scan**

- Multi-page scans that save as you go: close the app and pick a draft back up later.
- Every paper size that fits the glass, 100 to 1200 dpi, colour, gray or black and white.
- Long pages: scan the top and bottom halves of a page taller than the glass and Platen joins them.
- Passports: the front cover, photo page and address page on one A4 sheet at actual size, over two
  sheets with the full spreads, or on one sheet shrunk to fit. Pick the layout when you start.
- Page tools: rotate, straighten, crop, brightness and contrast, fill torn edges, reorder by dragging,
  retake, undo and redo.
- Export to PDF (colour, share-size, print-ready) or JPEG/PNG, with a searchable text layer.
- Shrink any PDF under a size limit, leaving out pages you don't need, and compare it with the original before saving.
- The printer's own Scan button can scan straight into the app.

**Copy**

- One page, two pages on one sheet, both sides of an ID card on one sheet, or a long page shrunk to fit.
- Copies, colour or black and white, scale, density.

**Print**

- PDFs and images, with the options the system print dialog hides or lacks: pick pages by clicking
  them, odd or even pages, several pages per sheet, reverse order, two-sided printing by hand with a
  prompt to flip the stack.

**Mac shortcuts**

- In Scan, select two pages with ⌘-click or ⇧-click and choose ID card. The default A4 layout puts
  the front and back side by side in 85.6 × 54 mm frames. Choose Stacked to put one above the other.
  Crop, rotate or swap either side, then add the sheet to the draft, save a PDF or open Print at 100%.
  Copy → ID card starts with two fresh scans.
- Use ⌘A to edit, print or export a whole selection. More has photo sheets, multiple pages on A4,
  perspective correction, markup, item extraction and a review for possible blanks and duplicates.
  Redactions replace pixels in new exports. Drafts keep the originals for undo.
- Choose a workflow in Scan settings and save it with the preset. Temporary scans keep working files
  until you end the scan or quit. Explicit exports stay in Saved scans.
- Print keeps your files across tabs and shows the physical sheet count. If a pass is interrupted,
  check which sheets came out before choosing where to resume.

**Device**

- Ink levels and status at a glance.
- Page counters, maintenance and network details, read from the printer's web page.
- Nozzle check and print head cleaning, with a warning when the inks a clean uses are low.

**On iPhone and Android**

The phone apps share the same core, so scanning, page tools, long pages, passports, export, shrink,
copy, print and device details work the same way. So do ID card and photo sheets, markup and
redaction, workflows, temporary scans, and resuming a stopped print.

- In a scan, select several pages to turn, clean up, split, print or export them together. The page
  sheets and the review for blanks and duplicates are under More.
- Search your drafts, delete several at once, or open saved files as a new scan to edit or merge them.
- Platen remembers print options for each printer, and shows when a printer is offline.

They differ from the Mac in a few places:

- Not available: searchable PDFs and copying text out of a scan (no OCR on the phone), and the
  printer's Scan button.
- Added: several printers saved with your own names for them; paper type and borderless printing;
  photos cropped to 4×6, 5×7 or square before printing; 4 in 1 and poster copies; and a warning when
  ink runs low.
- On Android, any app can print through Platen once it's turned on in Android's print settings. Scans
  are saved to Documents/Platen, or a folder you choose.
- On iPhone, scans are saved in the Files app under On My iPhone › Platen.
- PDFs and images opened or shared from other apps go straight to Print.

## Will it work with my printer?

| Feature | Needs |
| --- | --- |
| Scan, copy, long pages, page tools, export | A scanner that supports AirScan (eSCL). Most network all-in-ones from the last decade do. |
| Print, ink levels | A printer that supports AirPrint (IPP). |
| 1200 dpi scans, device details, print head cleaning, Scan button | Brother inkjet all-in-ones. These use the vendor's own protocols, worked out by observation. |

Platen has been developed and tested against one Brother inkjet all-in-one. The standard features
should work elsewhere, but they are untested on other makes. Reports and fixes are welcome.

Platen runs on macOS 13 or later, iOS 26 or later, and Android 12 or later (64-bit ARM phones, which
is nearly all of them). The core is plain Rust, so Linux and Windows are possible, but nobody has done
that work yet.

## Install

### Mac

1. Download the latest `.dmg` from [Releases](../../releases).
2. Drag Platen into Applications.
3. The app isn't notarized by Apple, so the first launch needs one extra step: right-click the app and
   choose **Open**, then **Open** again. If macOS still refuses, run:

   ```sh
   xattr -dr com.apple.quarantine /Applications/Platen.app
   ```

### Android

<a href="https://play.google.com/store/apps/details?id=com.kanamlabs.platen"><img alt="Get it on Google Play" src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" height="80"></a>

Or install the APK directly:

1. On the phone, download the latest `platen-…-android.apk` from [Releases](../../releases).
2. Open it. Android asks to allow installs from your browser or file manager the first time; allow it.
3. On first launch Platen asks to connect to a device on your local network. Pick your printer.

Updates install over the old version the same way, keeping your scans and settings.

### iPhone

There's no App Store release yet. Build it from source with Xcode onto your own iPhone; see
[`ios/README.md`](ios/README.md). With a free Apple ID the installed app stops opening after 7 days
until you build it again.

### Searchable PDFs (Mac)

For searchable PDFs, install Tesseract. Everything else works without it.

```sh
brew install tesseract          # English
brew install tesseract-lang     # other languages
```

Platen reads English by default. For other languages, list their Tesseract codes in
`~/Library/Application Support/Platen/ocr-languages`, for example `eng deu`.

## Using the printer's Scan button

Out of the box, pressing Scan on the printer does nothing useful without the vendor app running.
Platen can take its place:

1. Open **Device details** and tick **Scan into this app with the device's Scan button**.
2. If the printer's network settings access is off (it is by default), Platen shows the steps to turn
   it on, or does it for you. The printer restarts once.
3. Press Scan on the printer. On panels without a screen, press both Copy buttons together.

The page lands in the scan that's open, or a new one. This works while Platen is running.

## Command line

The release also includes `platen`, a terminal app and one-shot tool over the same core:

```sh
platen                               # interactive terminal app
platen --status                      # scanner and printer state, ink levels
platen --scan-to page.jpg --dpi 300  # scan one page to a file
platen --print file.pdf --copies 2   # print
platen --shrink in.pdf out.pdf 2     # shrink a PDF under 2 MB
platen --shrink in.pdf out.pdf 2 --skip 11-18   # same, without pages 11 to 18
platen --shrink in.pdf out.pdf --skip 11-18     # only leave out pages 11 to 18
```

For scripts and agents, pages can be scanned one command at a time, and `--json` gives machine-readable
output:

```sh
platen letter --add-page             # scan one page into the scan "letter"; repeat per page
platen letter --pdf letter.pdf       # write its pages to a PDF
platen --status --json               # also: --list, --add-page, --pdf
```

Run `platen --help` for the rest.

## Security and privacy

- Everything stays on your network. Platen makes no connections other than to your printer.
- The printer's admin password, if you enter one for Device details, is stored in the Keychain on Mac
  and iPhone, or on Android encrypted with a key held in the Android Keystore.
- The printer's web page uses a self-signed certificate, so Platen cannot verify it is really talking
  to your printer. On a network you don't trust, someone could pose as the printer and capture that
  password. Use Device details on your own network.
- The Scan button needs the printer's SNMP access set to read-write. That lets any device on your
  network change printer settings. Platen tells you this before it changes anything, and the setting
  can be turned back from the printer's web page.

Found a security problem? Please report it privately; see [SECURITY.md](SECURITY.md).

## Build from source

You need Rust (the version in `mise.toml`), Node 22 and pnpm.

```sh
git clone <this repository>
cd platen/app
pnpm install
pnpm tauri dev      # run the app
pnpm tauri build    # build Platen.app and a .dmg into target/release/bundle
```

```sh
cargo test --workspace            # core tests
cargo run -p platen-cli -- --help # the CLI
cd app && pnpm check              # frontend type check
```

The Android app also needs the Android SDK and NDK and `cargo-ndk`; see [CONTRIBUTING.md](CONTRIBUTING.md).

```sh
cd android && ./gradlew :app:assembleDebug   # builds the Rust core for Android and the app
```

The iPhone app needs Xcode and XcodeGen; see [`ios/README.md`](ios/README.md).

### Layout

| Path | What |
| --- | --- |
| `crates/core` | The library: scanning (eSCL and the native protocol), printing (IPP), stitching, PDF writing, OCR, sessions, the Scan button. |
| `crates/tui` | The `platen` command-line app. |
| `app` | The desktop app: Tauri 2 with a Svelte 5 frontend. Commands live in `app/src-tauri/src`. |
| `crates/mobile` | The phone apps' shared core, bound to Kotlin and Swift with UniFFI. |
| `android` | The Android app: Kotlin and Jetpack Compose. |
| `ios` | The iPhone app: SwiftUI. |
| `docs/protocols.md` | How the device protocols behave, including the vendor-specific ones. |

### Releasing

Bump the version in `app/package.json` and `Cargo.toml`, then push a matching tag:

```sh
git tag v0.3.0 && git push origin v0.3.0
```

The release workflow builds a universal app (Apple silicon and Intel), and publishes the `.dmg`,
the CLI and the signed Android APK to GitHub Releases. It can also send the Android bundle to Google
Play; see [`android/README.md`](android/README.md). The release notes are written from the commit
subjects since the last tag, grouped by their gitmoji (`.github/release-notes.sh`).

## Contributing

Issues and pull requests are welcome, especially reports from other printers: what worked, what
didn't, and the model. See [CONTRIBUTING.md](CONTRIBUTING.md) for setup and the ground rules.

## Licence

MIT. See [LICENSE](LICENSE).
