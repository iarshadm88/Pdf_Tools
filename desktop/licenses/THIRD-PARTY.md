# Used in Folix for Windows

None of these is under the AGPL or GPL alone.

| What | For | Licence |
|---|---|---|
| Kotlin, Kotlin coroutines and serialization, JetBrains Runtime API, Compose Multiplatform, Skiko (JetBrains) | the app and its window | Apache 2.0 |
| Skia (Google) | drawing the window | BSD 3-Clause |
| PDFium 161.0.8218 (Google and Foxit), built by bblanchon/pdfium-binaries | drawing PDFs | BSD 3-Clause and Apache 2.0, see `PDFium.txt` |
| Apache PDFBox 2.0.37, FontBox, Commons Logging | changing PDFs | Apache 2.0 |
| JNA 5.19.1 | calling PDFium and Tesseract | Apache 2.0 (its second licence, the LGPL, is not used) |
| Tesseract 5.5.3 and its English data | reading text in pictures | Apache 2.0 |
| Leptonica 1.87.0, with the picture libraries built into it | the same | BSD 2-Clause; libpng, zlib, libjpeg-turbo, libtiff, libwebp, giflib and OpenJPEG under their own permissive licences |
| GCC runtime libraries next to Tesseract | the same | GPL 3 with the GCC Runtime Library Exception, which allows use in any program |
| docx-preview, JSZip | laying out Word files | Apache 2.0; MIT |
| Java runtime (OpenJDK, JetBrains Runtime or Eclipse Temurin) | runs the app | GPL 2 with the Classpath Exception, which allows use in any program |
| Onest, Carlito, Tinos and the fonts for editing | letters | SIL Open Font License 1.1, Apache 2.0 |

Microsoft Edge lays out Word files. It is part of Windows and is not included.
