# Folix for Windows

Phase 5: recovery after a crash, large files, screen readers and larger letters, and the last missing pieces. The tools are in `folix/tools`, without anything of the window in them.

    ./gradlew run                       starts it
    ./gradlew test packageMsi           tests and makes the installer (on Windows)

    Folix --self-test FOLDER            does each hard thing with made-up files and writes report.txt
    Folix --tour FOLDER                 uses the window by itself, with mouse and keyboard, checks the files that
                                        come out of it, and keeps a picture of every screen

- `folix/Pdfium.kt` draws and reads PDFs. `folix/doc/Writer.kt` is the only place that writes them, and
  `folix/SafeSave.kt` lets a new file take the place of an old one only after it has been opened and checked.
- Marks are ordinary PDF annotations. What Folix needs to go on changing them stands beside them under `FolixMark`.
- `folix/desk` is what the window knows, `folix/ui` is how it looks.
- Settings, recent files and unsaved work are in `%APPDATA%\\Folix`. Passwords are never written anywhere.

`COPIED.md` lists what comes from the Android app. Test files are always made up: this repository is public.
