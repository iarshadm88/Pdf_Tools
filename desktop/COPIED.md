# What comes from the Android app

Copied from this repository at commit `ea91dc5` (branch `feature/redesign`, Folix 1.5).
When one of these is mended on one side, look at the other.

| File here | Comes from | What is different |
|---|---|---|
| `src/main/kotlin/folix/edit/LineEditor.kt` | `app/src/main/java/com/yourname/pdftoolkit/ui/viewer/LineEditor.kt` | package names only |
| `src/main/kotlin/folix/edit/LineReader.kt` | `…/ui/viewer/LineReader.kt` | package names only |
| `src/main/kotlin/folix/edit/TextFaces.kt` | `…/ui/viewer/TextFaces.kt` | package names only |
| `src/main/kotlin/folix/edit/FontFiles.kt` | `…/ui/viewer/FontFiles.kt` | package names only |
| `src/main/kotlin/folix/edit/PageGeometry.kt` | `…/ui/viewer/PageGeometry.kt` | package names only |
| `src/test/kotlin/folix/edit/LineEditorTest.kt` | `app/src/test/java/com/yourname/pdftoolkit/ui/viewer/LineEditorTest.kt` | runs without Android |
| `src/main/kotlin/folix/doc/PageRanges.kt` | `…/ui/viewer/PageRanges.kt` | package name only |
| `src/main/kotlin/folix/ui/LightboxIcons.kt` | `…/ui/design/LightboxIcons.kt` | six icons more, for windows |
| `src/main/kotlin/folix/doc/PageTint.kt`, the colours | `…/ui/viewer/PageTint.kt` | written anew around them |
| `src/main/kotlin/folix/doc/Marks.kt`, stamps and shapes | `…/ui/viewer/Markup.kt` | written anew around them |
| `src/main/kotlin/folix/doc/Writer.kt`, putting pages in order | `…/ui/viewer/PageArranger.kt` | also pages of other files, and turned ones |
| `src/main/kotlin/folix/tools/HeaderFooter.kt` | `…/domain/operations/PdfHeaderFooter.kt` | reading and writing the file; keeps a lock |
| `src/main/kotlin/folix/tools/Crop.kt` | `…/ui/crop/CropState.kt`, `CropWriter.kt`, `CropPages.kt` (content of a page), `…/ui/components/ToolPreview.kt` (CropMargins) | draws with PDFium |
| `src/main/kotlin/folix/tools/Forms.kt` | `…/ui/forms/PdfForm.kt`, `…/domain/operations/PdfFormFiller.kt` | put together, plain values |
| `src/main/kotlin/folix/tools/Watermark.kt` | `…/domain/operations/PdfWatermarker.kt` | written anew around it: colours, and all over the page |
| `src/main/kotlin/folix/tools/Letters.kt` | `…/ui/viewer/Lettering.kt` | outlines from the fonts of the computer |
| `src/main/kotlin/folix/tools/PageRebuild.kt`, hidden words | `…/ui/viewer/HiddenText.kt` | words come from PDFium |
| `src/main/kotlin/folix/edit/TextPicking.kt` | `…/ui/viewer/TextPicking.kt` | package name only |
| `src/main/kotlin/folix/edit/Typing.kt` | `…/ui/viewer/Typing.kt` | fonts come from Windows too |
| `src/main/kotlin/folix/ui/ToolMore.kt`, the field for typing | `…/ui/viewer/EditText.kt` | written anew around it, for a mouse |
| `src/main/kotlin/folix/tools/studio/ImpositionModel.kt`, `ImpositionEngine.kt` | `…/domain/imposition/` | package names only |
| `src/main/kotlin/folix/tools/Redactor.kt` | `…/ui/viewer/PdfEditWriter.kt` | written anew around it; checks its own result |
| `src/main/kotlin/folix/ui/Look.kt`, the colours | `…/ui/theme/Color.kt` | two colours more, for windows |

Used from `app/` while building, not copied: the Word page (`assets/docx_viewer`), the fonts for editing text
(`assets/text_faces`), licences, English for text reading (`fdroid/assets/tessdata`), the Onest font and the icon.
