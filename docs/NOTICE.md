# NOTICE

PDF Toolkit
Copyright 2024-2025 PDF Toolkit Contributors

This product includes software developed by third parties.

---

## About this fork

This is a modified version of PDF Toolkit by its original contributors
(https://github.com/Karna14314/Pdf_Tools), used under the Apache License 2.0.
Folix is an app by Mohammed Arshadullah.
Changes on the `feature/redesign` branch, from December 2026:

- the app is called Folix here and has a new icon (`docs/Folix-icon.svg`)
- a new design: palette, type, icons and shared components (`ui/theme`, `ui/design`)
- a new viewer in its own activity (`ui/viewer`, `ui/ViewerActivity.kt`,
  `ui/navigation/PdfRoutes.kt`), with page rotation, page sharing and redaction that removes text
- a PDF's own text can be changed (`LineReader.kt`, `LineEditor.kt`, `Paragraphs.kt`, `TextFaces.kt`)
- stamps, typed text and pictures can be moved, sized and turned after they are placed
- English only; rating prompts, feature requests and bug reports to the original developer are removed
- a new scan screen (`ui/scan`, `ScanToPdfScreen.kt`) around Google's document scanner; additions to `PdfScanner.kt`
- new home, files, tools and settings screens; history moved from a drawer into files
- one result screen for the tools, where the file can be renamed; changed files keep their name
- long PDFs: scroll handle, contents list, way back after a jump; search for PDFs on the phone
- underline, strikethrough, shapes and stamps moved from their own screen into the viewer
- opened documents are kept by `data/OpenDocumentStore.kt`
- page colours, bookmarks, reading aloud, pinned files, sorting, and previews of what a tool will do
- compressing to a size no longer mixes up two attempts made in the same millisecond
- pictures and several files shared from other apps are asked about instead of ignored
- an own list and photo grid to choose files from, where access to files is allowed
- the PDF's own text is changed right on the page, line by line or cell by cell
- a font file can be added for PDFs that only name their font
- cropping fits itself to the content, on any pages and in any shape, hides or deletes the edges, and works inside the viewer
- the page number tool became headers and footers: text, numbers, dates, chapters and a logo, which can be replaced or removed later
- repeated watermarks of other apps can be found and taken off; headers, footers and watermarks take any font and colour; text is edited in the letters of the PDF itself
- pages are dragged, removed and brought back in the viewer; forms are filled in on the page; compressing shows before and after
- the tool screens were written anew; watermarks take any script; page numbers, watermarks, OCR text and flattening follow turned pages; form values are drawn
- the PDF tool screens accept the PDF that is open in the viewer

Files that were modified say so at the top or are listed by
`git diff eb492c5 -- app`.

---

## Open Source Libraries Used

### Onest
- **License**: SIL Open Font License 1.1 (`app/src/main/assets/licenses/Onest-OFL.txt`)
- **Source**: https://github.com/googlefonts/onest
- **Copyright**: Copyright 2021 The Onest Project Authors

---

### Fonts for editing text
- **License**: SIL Open Font License 1.1, Caladea and Roboto Slab Apache License 2.0 (`app/src/main/assets/licenses/TextFaces-OFL.txt`)
- **Source**: Carlito, Liberation Sans, Serif and Mono, Caladea, Roboto, Open Sans, Gelasio and 51 families from Google Fonts; reduced and renamed

---

### PdfBox-Android
- **License**: Apache License 2.0
- **Source**: https://github.com/TomRoush/PdfBox-Android
- **Copyright**: Copyright 2017-2024 Tom Roush

PdfBox-Android is a port of Apache PDFBox for Android.
Licensed under the Apache License, Version 2.0.

---

### Apache PDFBox
- **License**: Apache License 2.0
- **Source**: https://pdfbox.apache.org/
- **Copyright**: Copyright 2002-2024 The Apache Software Foundation

Apache PDFBox is an open source Java tool for working with PDF documents.
Licensed under the Apache License, Version 2.0.

---

### Google ML Kit Text Recognition
- **License**: Apache License 2.0 (SDK), Google Mobile Services Terms (Models)
- **Source**: https://developers.google.com/ml-kit/vision/text-recognition
- **Copyright**: Copyright Google LLC

Google ML Kit provides on-device machine learning for mobile apps.
The SDK is licensed under Apache 2.0. Usage of the text recognition
models is subject to the Google APIs Terms of Service.

---

### uCrop (Image Cropping Library)
- **License**: Apache License 2.0
- **Source**: https://github.com/Yalantis/uCrop
- **Copyright**: Copyright 2017 Yalantis

uCrop is an image cropping library for Android.
Licensed under the Apache License, Version 2.0.

---

### CameraX
- **License**: Apache License 2.0
- **Source**: https://developer.android.com/jetpack/androidx/releases/camera
- **Copyright**: Copyright The Android Open Source Project

CameraX is a Jetpack support library for easier camera access.
Licensed under the Apache License, Version 2.0.

---

### Coil (Image Loading)
- **License**: Apache License 2.0
- **Source**: https://github.com/coil-kt/coil
- **Copyright**: Copyright 2021 Coil Contributors

Coil is an image loading library for Android backed by Kotlin Coroutines.
Licensed under the Apache License, Version 2.0.

---

### Glide (Image Loading)
- **License**: BSD, part MIT and Apache 2.0
- **Source**: https://github.com/bumptech/glide
- **Copyright**: Copyright 2014 Google LLC

Glide is a fast and efficient image loading library for Android.
Licensed under BSD-like license.

---

### Jetpack Compose
- **License**: Apache License 2.0
- **Source**: https://developer.android.com/jetpack/compose
- **Copyright**: Copyright The Android Open Source Project

Jetpack Compose is Android's modern toolkit for building native UI.
Licensed under the Apache License, Version 2.0.

---

### Material Design 3 Components
- **License**: Apache License 2.0
- **Source**: https://m3.material.io/
- **Copyright**: Copyright Google LLC

Material Design is a design system from Google.
Licensed under the Apache License, Version 2.0.

---

### Kotlin Coroutines
- **License**: Apache License 2.0
- **Source**: https://github.com/Kotlin/kotlinx.coroutines
- **Copyright**: Copyright JetBrains s.r.o.

Kotlin coroutines library for asynchronous programming.
Licensed under the Apache License, Version 2.0.

---

### AndroidX Libraries
- **License**: Apache License 2.0
- **Source**: https://developer.android.com/jetpack/androidx
- **Copyright**: Copyright The Android Open Source Project

AndroidX is the open-source project for developing Android apps.
Licensed under the Apache License, Version 2.0.

---

## License Texts

The Apache License 2.0 can be found at:
http://www.apache.org/licenses/LICENSE-2.0

A copy of the license is included in the LICENSE file in this repository.

---

## Acknowledgments

This application was created with the help of the open source community.
We thank all the contributors to these libraries for their excellent work.
