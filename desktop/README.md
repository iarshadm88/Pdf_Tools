# Folix for Windows

Phase 0: a small app that proves the hard parts. It opens and draws large PDFs, changes a line of text, reads
a scanned page, turns a Word file into a PDF, prints, and installs without an administrator.

    ./gradlew run                       starts it
    ./gradlew test packageMsi           tests and makes the installer (on Windows)

    Folix --self-test FOLDER            does each hard thing with made-up files and writes report.txt
    Folix --pictures FOLDER FILE.pdf    goes through the window and keeps pictures of it
    Folix --stress FOLDER FILE.pdf      opens and changes files as fast as it can

`COPIED.md` lists what comes from the Android app. Test files are always made up: this repository is public.

## Decided for later

- The viewer has a **Fit page** view: the whole page is in the window, and the arrow keys go to the next or
  the previous page at once, without scrolling. It is already in this version.
