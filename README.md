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

# Dot Tools

The second app in this repository (`tools/`). Instruments in the same black and orange dot-matrix style, plus an edge panel that slides in over any app.

Install it the same way: tap the newest `DotTools-<number>.apk` on the Releases page.

## Tools

- **Compass:** magnetic or true north, lock a bearing, point to a saved spot. Ticks every 15°, a firmer click at N, E, S and W.
- **Level:** flat (bubble) and edge modes, hold, set your own zero. Clicks when it is level.
- **Scale:** real millimetres or inches. Two lines to drag, so the object needn't sit on zero. Add keeps a running total for things longer than the phone. Calibrate against a bank card.
- **GPS:** coordinates, accuracy, altitude, speed, a dot sky plot of satellites. Copy, share, save spots.
- **Trail:** marks where you walk as a line of dots and always shows the way back to where you started: a bearing, a distance, and an arrow that turns as you turn. Saved spots are drawn on it. Keeps recording with the screen off. GPS only, so it works with no signal and no map.
- **Sun:** how much daylight is left, first and last light, where the sun rises and sets, and tonight's moon. Held flat, the dial's dot points at the sun, which also tells you when metal nearby is pulling the compass off. Worked out on the phone from the clock and your position.
- **Sound:** decibels with a dot history, peak and average, ±1 dB calibration.
- **Light:** lux with advice for reading, work and photos.
- **Torch:** brightness levels where the phone supports them, and SOS.
- **Counter:** tap to count, hold to reset (no "are you sure?").
- **Tuner:** chromatic, guitar, bass or ukulele. YIN pitch detection, accurate to well under a cent; the centre lights and clicks when you're within 3 cents. Adjustable A4.
- **Metronome:** turn the ring to set 20–300 BPM (a click per beat), tap the middle to start. Clicks are placed on exact audio frames, so it never drifts; the beat light and optional vibration follow the speaker's own clock. Tap tempo, beats per bar, subdivisions, keeps playing with the screen off. The edge handle pulses with the beat.
- **Timer:** turn the ring for minutes or seconds, or pick a preset. Rings through an exact alarm even with Dot Tools closed; +1 min from the notification.
- **Stopwatch:** laps with fastest and slowest marked; keeps time while the app is closed and across a restart.
- **Converter:** type once, see every unit at once. Length, area (with West Bengal bigha, katha, chhatak and decimal), weight (with tola and quintal), volume, temperature, speed, and lakh and crore.

## Chamber

A sealed space for photos, videos, voice notes, files and notes, behind the torch. Nothing on any screen says it is there.

- **Make one:** the first time Dot Tools opens on a phone, a one-time setup asks for the chamber's key: a phrase, a brightness and a speed. Seal it or skip; the screen never appears again. Outside a chamber, that screen is the only mention of one anywhere in the app.
- **Open it:** the same brightness, the same speed, the same phrase in the Morse box, then **Flash message**. Pressed or held, the button does the same thing; with any other key the torch simply flashes the message. Chambers made before the speed counted open once without it, and from then on the speed they were opened at is part of the key.
- **Type or tap:** the Morse box takes typing or taps on a key (short tap for a dot, longer for a dash; a pause ends the letter, with a code chart one tap away). Typing uses a text box the keyboard is told not to learn from, so the phrase never turns up in its suggestions or anything it syncs.
- **Inside:** tabs for photos, videos, audio, files and notes. Move in any file from the phone; take photos with the chamber's own camera (straight from the camera to a sealed file, never in the gallery); record voice notes (sealed as they record); write notes. Swipe between photos and videos, tap for full screen, pinch or double-tap to zoom. Hold any item to choose several, then move them out to a folder or delete them. Sound, PDFs and text open inside too. Screenshots are blocked and the chamber does not appear in recent apps.
- **Moving in:** the screen stays awake while big files are sealed. Removing the originals afterwards uses Android's own delete prompt, which works for anything stored on the phone; copies in a cloud stay there.
- **Locks itself** when you leave the app (optional), after a minute or five untouched (or never), with the lock button, with Back, or by shaking the phone (optional).
- **Another chamber:** made in a chamber's settings, with its own key. It is sealed empty and opens from the torch like any other. Neither shows that the other exists. Up to eight.
- **Sealed backup:** one locked file with everything in a chamber, to keep anywhere. Bring one in from a chamber's settings with the phrase, brightness and speed it was made with; everything in it moves into the open chamber. On a new phone: set up a chamber, then bring the backup into it.
- **Every phone has a key file** from the first launch, chamber or not, so its presence says nothing.
- **No way back in.** Forget the phrase, the brightness or the speed, or uninstall Dot Tools, and that chamber is gone for good. A sealed backup is the only spare.

How it is protected: every item is encrypted with its own key (AES-256-GCM, in 64 KB pieces). Those keys sit in an index encrypted with the chamber's master key. The master key is unwrapped only by the phrase, brightness and speed, run through a slow function (PBKDF2, 200,000 rounds) and then through a key held in the phone's secure hardware, so files copied off the phone can't be attacked by guessing phrases on a faster computer. The chamber's files are left out of Android's cloud backup. Dot Tools has no internet permission, so nothing in it can be sent anywhere. It asks for the camera only when the chamber's camera is first opened.

What it does not protect against: someone who watches you put the phrase in; a phone that is already compromised; originals you moved in but that were already backed up to a cloud. Removing an original is a normal delete, not a secure wipe.

## Edge panel

- A short column of dots on the edge. It rests translucent and wakes when you touch it.
- Pull it and the panel follows your finger, then springs open or shut. Tap opens it too; tap outside, swipe it back, or use Back to close.
- One tool at a time. The button at the top picks which: tap it for the list, or swipe along it to step through tools.
- In Edge panel settings, any tool can be set to Full: it then takes the whole height of the screen, flush with the edge, and the top bar folds into a small switcher in the corner. The scale is Full by default.
- Hold the handle to toggle the torch without opening anything.
- Everything is set in the app and changes the live handle as you go: side, position, length, thickness, resting visibility, panel width and height, which tools and in what order.
- The handle stays inside Android's 200 dp gesture allowance, so Back still works on the rest of that edge.

## Testing

Every push runs the maths tests (pitch detection, unit tables, metronome timing, the chamber's encryption, sun and moon positions against published times) and an emulator check that opens every screen, drives the edge panel (swipe, Back, tap outside, fast switching between full-height and normal tools), fires 5,000 random taps, and fails on any crash or freeze. Screenshots land on the `qa` branch.

The emulator check also walks a trail by feeding positions through the emulator's GPS, and goes through the chamber the way a person would: it types a phrase into the Morse box, holds Flash message, seals a chamber, fills it, opens every viewer, locks it, checks that a different phrase opens nothing and the right one opens it again with its contents, checks that leaving the app locks it, and searches the chamber's files on disk for anything readable.

Branches other than `main` get the same checks without a release (`.github/workflows/check-tools.yml`); their screenshots land on the `qa-pr` branch and their test APKs on the `test-build` branch.

## Style

Every tool follows one style, set in Style: accent colour, dot-matrix or plain numbers, dotted or lined dials, black or charcoal ground, full or minimal dial labels, and touch feedback off, soft or full.

## Built with

Kotlin and Jetpack Compose, Android's PdfRenderer for drawing pages, [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) for editing, and the ML Kit document scanner. Fonts: Doto and Geist (SIL Open Font License, see `licenses/`).

## Signing

Every build is signed with the same key so updates install over each other. The key lives in GitHub's secret storage: `DOT_KEYSTORE_BASE64` (the key file, base64) and `DOT_KEYSTORE_PASSWORD`, under Settings › Secrets and variables › Actions. The workflows decode it for each build. Until those secrets exist, builds fall back to the old copy in `keystore/`, which is removed once they do. Anyone with the key could sign an app that replaces Dot Tools and opens its chamber, so it must never be shared.
