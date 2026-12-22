# Folio: design

**Why:** the owner is tired of PDF viewers full of ads. Folio is a PDF app for a Samsung Galaxy S24 FE
that opens PDFs received from other apps, has the everyday PDF tools, and never shows an ad.

## Goals
- Appears under "Open with" and in the share sheet for PDFs, and can be set as default.
- Read: smooth zoom, search, select and copy text, contents, bookmarks, links, night mode, go to page, remembers the page.
- Mark up: highlight, underline, strike out, draw, text, notes, signature, fill forms, delete a mark.
- Pages: reorder, rotate, delete, extract, merge, split.
- Create and convert: camera scan, images to PDF, PDF to images, OCR (Latin script, so Portuguese works).
- Finish: compress, add/remove a known password, watermark, page numbers, print, share.
- Home (Files / Tools / Scan) with recents and "continue reading". Modern Material 3 look, light and dark.

## Non-goals
Rewriting existing PDF text, Word conversion, cryptographic signatures, cloud sync, breaking unknown passwords.

## Constraints
- Kotlin + Jetpack Compose. arm64 only (S24 FE). minSdk 31.
- No ads, analytics or account. Internet is allowed if needed; nothing needs it, so the permission is removed
  and a test pins that.
- Edits never touch the original unless the user picks "Overwrite original".
- Marks are standard PDF annotations, so other apps show them.
- Restricted PDFs (owner password) need that password before they can be edited.

## Approaches
1. **Native Kotlin, PDFium to render and PDFBox to edit (picked).** Fast, offline, permissive licences.
2. Flutter / web wrapper: portable, but weaker "Open with" and large-file handling, and only one phone matters.
3. MuPDF for everything: excellent engine, but AGPL.

## Shape
- Opening a PDF copies it into private storage, because a "received" file's access often expires. That copy
  drives recents. Each edit writes a new version file, which gives undo/redo and survives the app being killed.
- Tools started from the Tools tab pick a file, then open it in the viewer with that tool showing, so each
  tool exists once.
