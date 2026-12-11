# Student Camera

Android camera app for photographing hundreds of students in a row for ID cards.

- Sequential file names: P1.jpg, P2.jpg… (prefix and start number per session)
- The last saved file name shown large on screen, for writing on the student's form
- Millimetre frame guide (default 35 × 45 mm), grid lines, pinch zoom, tap to focus, flash, HDR
- Saves straight to a USB OTG pendrive (pick its folder once) or to Pictures/StudentCamera
- Every photo is read back and checked after saving; if the USB is pulled out, photos wait safely in app storage and save on Retry
- Numbers are reserved in a database before each shot, so a crash never repeats or skips a number
- One folder per session (school / class), gallery with delete and retake, undo last photo

## Get the APK

Every push to `main` builds a signed APK with GitHub Actions:

1. Open the **Releases** page of this repo (or **Actions → latest run → Artifacts**).
2. Download `StudentCamera.apk` on your phone and install it (allow "Install unknown apps" once).

New builds install over old ones, because the signing key is fixed (`app/signing.keystore`).
That key is for this personal app only — don't reuse it for a Play Store app.

## Using a USB pendrive

1. Plug in the pendrive with an OTG adapter.
2. Settings → Save to → USB pendrive → choose the pendrive (or a folder on it).
3. Photos go to `<pendrive>/<School - Class>/P1.jpg`, `P2.jpg`, …

## Build locally

Android Studio (JDK 17, Android SDK 34): open the folder and run, or `gradle assembleRelease`.
