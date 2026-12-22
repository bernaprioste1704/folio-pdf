# Folio

A PDF app for Android with no ads, no account and no internet access. Made for a Galaxy S24 FE.

![Files, marking up, organising pages, night pages](docs/screens.png)

## Install on the phone

1. On the phone, sign in to GitHub in the browser and open this repository's **Releases**.
2. Download `Folio-1.0.0.apk` and open it. Allow your browser to install apps when Android asks.
3. If Samsung blocks it, turn off **Settings > Security and privacy > Auto Blocker**, install, and turn it back on.
4. Open Folio, tap **Choose Folio**, pick Folio and then **Always**. PDFs you receive now open here.

## What it does

- **Read**: zoom, search (ignores accents), copy, contents, bookmarks, links, night pages, remembers your page
- **Edit**: highlight, underline, strike out, draw, write, notes, sign, fill in forms, undo and redo
- **Pages**: move, turn, delete, extract, insert, merge, split
- **Make and convert**: scan paper, photos to PDF, PDF to photos, recognise text in scans
- **Finish**: compress, add or remove a password, watermark, page numbers, print, share

The original file is only changed if you choose **Overwrite the original**.

Not included: rewriting a PDF's existing text, converting to Word, and certificate-based digital signatures
(Sign places a picture of your signature).

## Build

Needs JDK 17 or newer and the Android SDK (platform 37.2).

    ./gradlew assembleDebug                 # app
    ./gradlew testDebugUnitTest             # quick tests
    ./gradlew connectedDebugAndroidTest     # full tests, on a connected phone or emulator

After changing dependencies, try **Recognise text** in a release build too: code shrinking can break it there only.

### Signing

Release builds are signed with the key described in `~/.android/folio/signing.properties`, which is not in this
repository. Back that folder up. Without it, a new version can't be installed over the old one.

## How it is put together

- `pdf/`: operations on files, with no interface. PDFium draws and reads text, PDFBox edits.
- `data/`: the library of opened documents and the unsaved versions of each.
- `ui/`: the screens, in Jetpack Compose.

Uses PDFium (BSD), PDFBox-Android (Apache 2.0), pdfiumandroid (Apache 2.0) and Reorderable (Apache 2.0). Text recognition
and the scanner are Google ML Kit, under Google's terms.
