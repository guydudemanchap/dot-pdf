# Dot PDF

A black and matte orange PDF reader and editor for Android, in the Nothing style. Everything runs on the phone: no account, no ads, no watermarks.

## Install on your phone

1. Open this repository's **Releases** page on your phone.
2. Tap the newest `DotPDF-<number>.apk`.
3. Tap **Install**. If Android asks, allow your browser to install unknown apps.

Every push to `main` builds a new APK automatically (see **Actions**). Newer builds install over older ones and keep your files.

## What it does

- **Read:** smooth scrolling, pinch and double-tap zoom, night pages, page marks with notes, contents, page thumbnails, find with highlights, read aloud, focus mode, resume where you stopped. Links inside the PDF work, and a dot rail on the right edge scrubs through pages.
- **Select text:** hold a word, drag the handles, then copy, share, highlight, underline or strike through.
- **Mark up:** pen, highlighter, eraser, text boxes, undo and redo. Edits are written into the PDF when you tap Save, and the original can be restored. Your pen colours and last tool are remembered.
- **Sign:** draw a signature once, place it on any page, move and resize it. Photos can be inserted the same way.
- **Fill forms:** type into fields, tick boxes, pick options, and optionally lock the answers.
- **Pages:** hold any page for rotate, duplicate, insert blank, extract, share or save as image, and delete, each with Undo. Organize lets you drag pages to reorder, select many at once, and add another PDF.
- **Tools:** scan with the camera (edge detection), photos to PDF, merge PDFs, compress, lock with a password, unlock locked PDFs.
- **Open with:** appears in Android's "Open with" and Share menus for PDFs.
- **Saves to your file:** PDFs opened with Open update the original file on your phone when you save. Turn this off per file from its menu in the library.
- **Print:** through Android's print screen.
- **Touch:** light ticks as pages pass, detents on the scrubber and when dragging pages, handle ticks while selecting, and a small dot-dot-click on Save. Off switch in Settings.
- **App icon:** six icons to choose from in Settings (the sliders at the top of the library), switched without reinstalling.

## Built with

Kotlin and Jetpack Compose, Android's PdfRenderer for drawing pages, [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) for editing, and the ML Kit document scanner. Fonts: Doto and Geist (SIL Open Font License, see `licenses/`).

## Signing

`keystore/dotpdf.jks` signs every build so updates install over each other. Keep this repository private; anyone with the key could sign an app that replaces this one.
