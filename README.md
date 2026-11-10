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
- **Page tone:** Paper, Warm, Mono or Night, picked from More in the reader. Warm is cream paper for the evening, Mono turns pages grey so your own marks are the only colour, Night turns white pages black. Only the view changes, never the PDF.
- **Touch:** light ticks as pages pass, detents on the scrubber and when dragging pages, handle ticks while selecting, and a small dot-dot-click on Save. Settings has Off, Soft (no ticks as pages pass) and Full.
- **Volume keys:** optional. Volume down scrolls on by most of a screen, Volume up goes back. They stay volume keys while a PDF is read aloud or a sheet is open.
- **Style:** in Settings (the sliders at the top of the library): one of six accent colours, a black or charcoal ground, and dot-matrix or plain page numbers. The same choices as Dot Tools, so the two apps can match.
- **App icon:** six icons to choose from in Settings, switched without reinstalling.

# Dot Tools

The second app in this repository (`tools/`). Instruments in the same black and orange dot-matrix style, plus an edge panel that slides in over any app.

Install it the same way: tap the newest `DotTools-<number>.apk` on the Releases page.

## Tools

- **Compass:** magnetic or true north, lock a bearing, point to a saved spot. Ticks every 15°, a firmer click at N, E, S and W.
- **Level:** flat (bubble) and edge modes, hold, set your own zero. Clicks when it is level.
- **Scale:** real millimetres or inches. Two lines to drag, so the object needn't sit on zero. Add keeps a running total for things longer than the phone. Calibrate against a bank card.
- **GPS:** coordinates, accuracy, altitude, speed, a dot sky plot of satellites. Copy, share, save spots.
- **Sound:** decibels with a dot history, peak and average, ±1 dB calibration.
- **Light:** lux with advice for reading, work and photos.
- **Torch:** brightness levels where the phone supports them, and SOS.
- **Counter:** tap to count, hold to reset (no "are you sure?").
- **Tuner:** chromatic, guitar, bass or ukulele. YIN pitch detection, accurate to well under a cent; the centre lights and clicks when you're within 3 cents. Adjustable A4.
- **Metronome:** turn the ring to set 20–300 BPM (a click per beat), tap the middle to start. Clicks are placed on exact audio frames, so it never drifts; the beat light and optional vibration follow the speaker's own clock. Tap tempo, beats per bar, subdivisions, keeps playing with the screen off. The edge handle pulses with the beat.
- **Timer:** turn the ring for minutes or seconds, or pick a preset. Rings through an exact alarm even with Dot Tools closed; +1 min from the notification.
- **Stopwatch:** laps with fastest and slowest marked; keeps time while the app is closed and across a restart.
- **Converter:** type once, see every unit at once. Length, area (with West Bengal bigha, katha, chhatak and decimal), weight (with tola and quintal), volume, temperature, speed, and lakh and crore.

## Edge panel

- A short column of dots on the edge. It rests translucent and wakes when you touch it.
- Pull it and the panel follows your finger, then springs open or shut. Tap opens it too; tap outside, swipe it back, or use Back to close.
- One tool at a time. The button at the top picks which: tap it for the list, or swipe along it to step through tools.
- In Edge panel settings, any tool can be set to Full: it then takes the whole height of the screen, flush with the edge, and the top bar folds into a small switcher in the corner. The scale is Full by default.
- Hold the handle to toggle the torch without opening anything.
- Everything is set in the app and changes the live handle as you go: side, position, length, thickness, resting visibility, panel width and height, which tools and in what order.
- The handle stays inside Android's 200 dp gesture allowance, so Back still works on the rest of that edge.

## Testing

Every push runs the maths tests (pitch detection, unit tables, metronome timing) and an emulator check that opens every screen, drives the edge panel (swipe, Back, tap outside, fast switching between full-height and normal tools), fires 5,000 random taps, and fails on any crash or freeze. Screenshots land on the `qa` branch.

## Style

Every tool follows one style, set in Style: accent colour, dot-matrix or plain numbers, dotted or lined dials, black or charcoal ground, full or minimal dial labels, and touch feedback off, soft or full.

## Built with

Kotlin and Jetpack Compose, Android's PdfRenderer for drawing pages, [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) for editing, and the ML Kit document scanner. Fonts: Doto and Geist (SIL Open Font License, see `licenses/`).

## Signing

`keystore/dotpdf.jks` signs every build so updates install over each other. Keep this repository private; anyone with the key could sign an app that replaces this one.
