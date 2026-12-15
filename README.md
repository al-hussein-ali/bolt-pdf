<div align="center">

<img src="docs/logo.png" alt="Bolt PDF Logo" width="120" height="120" />

# Bolt PDF

**A fast, lightweight, privacy-first PDF reader & toolkit for Android — powered by a Rust + PDFium native core and Jetpack Compose.**

[![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Rust](https://img.shields.io/badge/Core-Rust%20%2B%20PDFium-DEA584?style=flat-square&logo=rust&logoColor=black)](https://www.rust-lang.org)
[![Architecture](https://img.shields.io/badge/ABI-arm64--v8a-blue?style=flat-square)](#building-from-source)
[![Website](https://img.shields.io/badge/Website-GitHub%20Pages-222222?style=flat-square&logo=githubpages&logoColor=white)](https://al-hussein-ali.github.io/bolt-pdf/)

[Website](https://al-hussein-ali.github.io/bolt-pdf/) • [Privacy Policy](https://al-hussein-ali.github.io/bolt-pdf/privacy.html) • [Releases](https://github.com/al-hussein-ali/bolt-pdf/releases)

</div>

---

## Features

- **Blazing-Fast Native Rendering** — Powered by a Rust (`pdf_core`) engine wrapping PDFium (`pdfium-render`), memory-mapped I/O (`memmap2`), an adaptive Android `LruCache` (16–96 MB scaled to device RAM) with frame-0 cache hits, cancelable render queue with visible-page priority, scrollbar-drag render deferral, up to **10× zoom** with `4096px` high-DPI tiles, adjacent-page prefetching, GPU-accelerated night mode, and zero-copy JNI bitmap transfers (`NativeZeroCopy`).
- **Smart Text Selection & Clean Arabic Copy (LTR, RTL & Mixed BiDi)** — Word-accurate initial selection using geometric glyph spacing and punctuation boundaries (including Arabic punctuation), teardrop handles anchored to baseline corners, and clean Arabic copy with حركات (tashkeel) via `NFKC` normalization, base-glyph gap tracking, and faux-bold duplicate collapsing (`كلّلّ` → `كلّ`).
- **Full-Text Search & Reading State** — Fast in-document search, bookmarks/favorites (preserved even when removed from Recent), direct single-file delete on On-Device PDFs, and automatic reading progress persistence backed by bundled SQLite (`rusqlite`, `bolt_pdf.db`).
- **Built-in PDF Editor** — Add and position text boxes anywhere on pages (tap-to-place, drag handle, pinch-to-zoom, font size/bold/color/white-fill styling, and automatic RTL/LTR direction), organize pages (select, reorder, swap two pages, rotate, duplicate, delete, add blank pages, insert images), undo/redo, and save as a new file or overwrite — all processed on-device in Rust (`apply_pdf_edits`).
- **On-Device PDF, EPUB & HTML Tools** — Accessible directly from the **Tools** floating button on Home, Settings, or PDF-specific actions in each card's 3-dot menu: Merge, Split, Images-to-PDF (`tools.rs`), **PDF to Text (`.txt`)** (with scanned-PDF detection & cached-file fallback), **EPUB to PDF (`.pdf`)** & **HTML to PDF (`.pdf`)** with full CSS, embedded images, and native Arabic RTL/harakat shaping via Android `WebView` + `PdfDocument`, and **EPUB to Text (`.txt`)** — all with Save As destination/filename picker, empty-file cleanup, live progress overlays, and zero third-party server uploads.
- **Built-in Markdown Reader** — Native Markdown viewer with GFM tables, callouts, task lists, clickable links, and automatic RTL/LTR direction support.
- **Private Google Drive Cloud Sync & Scheduled Backup** — Optional sync using Google Drive's isolated `appDataFolder` (`drive.appdata` scope) for Recent & On-Device PDFs, reading progress, and favorites — featuring SHA-256 deduplication, conflict resolution, a full-screen **Manage Drive Storage** view (visual progress bar with **Used**, **Remaining**, and **Total** quota in MB/GB/TB plus file listing/deletion), live **progress & completion notifications** for both manual and scheduled background uploads/syncs, and **WorkManager daily Auto-Upload & Auto-Sync** (custom schedule, Wi-Fi-only option, keep/replace old edited versions, active-reader protection, and instant progress sync on close).
- **Multi-Language Interface** — Built-in **English** and **Arabic (العربية)** UI with automatic RTL support, Android per-app language integration, and zero-code XML localization ([add a language](TRANSLATING.md)).

---

## Tech Stack

| Layer | Technologies |
| :--- | :--- |
| **Android UI** | Kotlin, Jetpack Compose (BOM `2024.10.01`), Material 3, ViewModel + StateFlow, Coroutines |
| **Native Bridge** | UniFFI (`0.28`), JNA (`5.14.0`), custom JNI zero-copy bitmap surface (`android_jni.rs`) |
| **Rust Core (`pdf_core`)** | Rust (2021 edition), `pdfium-render` (`0.8`), `rusqlite` (`0.32`, bundled), `memmap2`, `lru`, `image`, `sha2`, `parking_lot` |
| **Cloud Sync & Background Work** | Google Play Services Auth (`21.2.0`), Google Drive REST API v3 (`drive.appdata`), OkHttp (`4.12.0`), AndroidX WorkManager (`2.10.0`) |
| **Build & Size Optimization** | `opt-level = "z"`, fat LTO, `codegen-units = 1`, `panic = "abort"`, symbol stripping, R8 minification & resource shrinking |

---

## Project Structure

```text
.
├── android/                        # Android Studio / Gradle project (com.bolt.pdf)
│   └── app/src/main/java/com/bolt/pdf/
│       ├── MainActivity.kt         # App entry point & navigation host
│       ├── PdfViewModel.kt         # State management, library & sync orchestration
│       ├── GoogleDriveSyncManager.kt # Google Sign-In & Drive appDataFolder REST client
│       ├── DriveAutoSyncWorker.kt  # WorkManager daily Auto-Upload/Auto-Sync, notifications & BoltEngineHolder
│       ├── EpubConverter.kt        # Pure-Kotlin EPUB/HTML to PDF (RTL/harakat) & EPUB to Text converter
│       ├── NativeZeroCopy.kt       # Direct JNI bitmap rendering bridge
│       └── ui/
│           ├── HomeScreen.kt       # Recent, On Device & Favorites library screen
│           ├── home/               # Modular Home top bars, tabs, cards, dialogs & filters
│           │   ├── HomeTopBars.kt
│           │   ├── HomeTabContent.kt
│           │   ├── HomeCards.kt
│           │   ├── HomeDialogs.kt
│           │   └── HomeFilterSort.kt
│           ├── ReaderScreen.kt     # PDF viewer, zoom & GPU night mode
│           ├── reader/             # Reader controls & BiDi text selection
│           │   ├── ReaderControls.kt
│           │   └── ReaderTextSelection.kt
│           ├── PdfToolsScreens.kt  # On-device PDF toolkit UI
│           ├── editor/             # Modular PDF editor: Add Text & Pages organizer
│           │   ├── PdfEditorScreen.kt
│           │   ├── TextEditorWorkspace.kt
│           │   ├── PageOrganizerWorkspace.kt
│           │   ├── EditorDialogs.kt
│           │   └── PdfEditorModels.kt
│           ├── MarkdownReaderScreen.kt # Built-in Markdown reader screen
│           ├── markdown/           # Markdown parser, RTL/LTR detector & block views
│           │   ├── MarkdownParser.kt
│           │   └── MarkdownBlockViews.kt
│           ├── SettingsScreen.kt   # Theme, language & Cloud Sync settings
│           ├── AppStrings.kt       # Resource-backed localization & locale helper
│           ├── DismissibleSnackbarHost.kt # Swipe-to-dismiss snackbar host
│           └── Theme.kt            # Material 3 theming
├── pdf_core/                       # Rust native PDF engine (cdylib + staticlib + rlib)
│   └── src/
│       ├── lib.rs                  # UniFFI public API & core initialization
│       ├── renderer.rs             # PDFium page rendering & text extraction
│       ├── cache.rs                # LRU page & bitmap cache
│       ├── search.rs               # Full-text PDF search
│       ├── db.rs                   # SQLite library, progress & favorites storage
│       ├── tools.rs                # On-device PDF manipulation tools
│       ├── android_jni.rs          # Zero-copy Android Bitmap JNI integration
│       └── bin/uniffi-bindgen.rs   # UniFFI Kotlin bindings generator
├── scripts/                        # Cross-compilation & UniFFI build scripts
│   ├── build_android.ps1           # Windows PowerShell build script
│   └── build_android.sh            # Linux/macOS build script
├── docs/                           # GitHub Pages landing page & Privacy Policy
├── logos/                          # Brand vector & raster assets
├── Cargo.toml                      # Rust workspace & release size-optimization profile
└── use-project-env.ps1             # Local toolchain environment helper (Windows)
```

---

## Building from Source

### Prerequisites

- **Android SDK** (`compileSdk 36`, `minSdk 26`, `arm64-v8a` NDK)
- **JDK 17**
- **Rust** toolchain with `aarch64-linux-android` target (`rustup target add aarch64-linux-android`)
- **PDFium** prebuilt Android (`arm64-v8a`) library

### Build Steps

1. **Build the Rust native library & generate UniFFI Kotlin bindings:**
   ```powershell
   # Windows (PowerShell)
   .\scripts\build_android.ps1
   ```
   ```bash
   # Linux / macOS
   ./scripts/build_android.sh
   ```

2. **Build the Android APK:**
   ```powershell
   cd android
   .\gradlew assembleDebug     # or .\gradlew assembleRelease (requires keystore.properties)
   ```

---

## Privacy & Security

- **Local-First by Default:** All PDF rendering, search, and document tools run 100% locally on your device.
- **Scoped Cloud Sync:** When you choose to enable Google Drive Sync, Bolt PDF only requests the `https://www.googleapis.com/auth/drive.appdata` scope — it can only access its own hidden app data folder and **cannot** read or modify any other files in your Google Drive.
- Read the full [Privacy Policy](https://al-hussein-ali.github.io/bolt-pdf/privacy.html).

---

## Contributing Translations

Want to translate Bolt PDF into your language? You only need to add a single `strings.xml` file — no Kotlin code changes required. See [TRANSLATING.md](TRANSLATING.md) for the step-by-step guide.
