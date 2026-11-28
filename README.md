# In Situ — field photo check for archaeology

**In Situ checks every excavation record photo the moment it is taken, offline, so mistakes are caught while the
scene still exists.** A find lifted or a layer dug away cannot be photographed again; a wrong context number on the ID
board, a missing scale or north arrow, a blurred or dark shot is usually only noticed weeks later at the desk.

Built for the **#BuildHybridAI 2026** hackathon with **Firebase AI Logic hybrid inference**: Gemini Nano on the phone
in the trench (no signal needed), the cloud model before fieldwork to prepare a site guide, and Gemini Nano in Chrome
at the desk for review.

| Platform | What it is |
|---|---|
| **Android** (`android/`) | In Situ camera + photo register. Checks run on the device after every shot. |
| **Web / Chrome** (`web/`) | In Situ Desk: prepare the site guide (cloud), review the phone's export (browser, on-device first). |

## Try it

- **Demo video (2:34):** https://youtu.be/2278PE9ptCY
- **In Situ Desk (hosted):** https://dig-photo-check-lrlr.web.app — desktop Chrome. *Review* tab: drop the sample
  export from the [Releases page](https://github.com/raphael1063/in-situ/releases/tag/v1.0-hackathon) (10 archive photos already checked on a phone). *Prepare* tab: add a few photos of
  one find type and let the cloud write a site guide.
- **Android test build:** `in-situ-judge.apk` on the Releases page (Android 8+). Gemini Nano checks need a phone with
  Nano through AICore (tested on Galaxy S26). On other phones choose **Allow cloud** when asked and the same checks run
  in the cloud; choose **Phone only** to see what an offline phone without Nano does.
- **Quick test without a field trip:** write "T3 1012" on a sheet of paper as an ID board, put a ruler next to it, set
  the context on the camera screen to "T3 1013" and take the photo: the ID-board warning appears over the viewfinder.

## What it does

1. **Before fieldwork (Desk, cloud).** Add a few reference photos per find type. The cloud model
   (`InferenceMode.ONLY_IN_CLOUD`) writes how these finds look *at this site*; you approve the text and set the project's
   photo rules (scale / ID board / north arrow required per shot type, shot-number prefix, human remains kept on the
   phone). Download `guide.json` and import it on the phone.
2. **In the trench (phone, on device).** Shoot as usual; the camera never waits. Each photo is checked in the
   background and a strip appears over the viewfinder only if something needs a look:
   - **ID board** read with ML Kit OCR and compared with the register line (context number); text OCR found but could
     not confirm is cut out and **transcribed by Gemini Nano** — OCR finds *where*, Nano reads *what*.
   - **Scale** by a pattern detector with a paint-colour check, then Gemini Nano if the detector found none.
   - **North arrow**, **expected find in view**, **framing** (find cut off) by Gemini Nano.
   - **Focus** and **light** by on-device rules.
   - Direction (compass, true north with the site position), shot number, duplicates and gaps are recorded.
   - Cloud use is a per-site decision asked once: **off** → `ONLY_ON_DEVICE` (photos never leave the phone; what Nano
     cannot check is marked "not checked on device"); **on** → `PREFER_ON_DEVICE` (Nano first, cloud only when Nano
     declines). Photos of human remains can be kept on the phone regardless.
3. **Before moving on.** One screen per context lists what is still open (warnings, missing pre/mid/post shots,
   skipped or duplicated numbers) while you can still retake.
4. **At the desk (Desk, browser).** Drop the phone's export (photos + register CSV + records). Nothing is uploaded.
   Work through "needs review", recheck a photo with **Gemini Nano in Chrome** (`PREFER_ON_DEVICE` / `ONLY_ON_DEVICE`
   by the site's consent), answer each warning, download the reviewed register.

People stay in charge: every warning can be answered ("check is wrong", "right", "checked by eye"), shots can be voided
(the number stays in the register), and the export keeps both the machine result and the person's answer.

## Where Firebase AI Logic is called

| Code | Mode | Purpose |
|---|---|---|
| [`android/.../check/Hybrid.kt`](android/app/src/main/java/com/lrlr/digphotocheck/check/Hybrid.kt) | `PREFER_ON_DEVICE` / `ONLY_ON_DEVICE` | every saved-photo question, by site consent |
| [`android/.../check/PhotoChecker.kt`](android/app/src/main/java/com/lrlr/digphotocheck/check/PhotoChecker.kt) | via `Hybrid` | find, scale, north arrow, framing, board transcription |
| [`android/.../check/GuideWriter.kt`](android/app/src/main/java/com/lrlr/digphotocheck/check/GuideWriter.kt) | `ONLY_IN_CLOUD` | site guide from reference photos |
| [`android/.../Ai.kt`](android/app/src/main/java/com/lrlr/digphotocheck/Ai.kt) | — | Firebase AI Logic entry point (Gemini Developer API + on-device extension) |
| [`web/src/ai.js`](web/src/ai.js) | `ONLY_IN_CLOUD`, `PREFER_ON_DEVICE`, `ONLY_ON_DEVICE` | guide writing; recheck with Chrome's built-in Gemini Nano |

App Check protects every call (debug provider in debug builds, Play Integrity in release; reCAPTCHA v3 or a debug token
on the web).

## Accuracy

Measured on 463 real excavation photos from public archives, on a Galaxy S26, cloud off. Highlights (same 205 edge-case
photos, first → current build): north arrow found 22 → 49 / 121, ID board read 32 → 56 / 71, scale 84 → 108 / 122.
Well-taken photos pass with no warning 31 / 40. Details, method and what did *not* work:
[docs/ACCURACY.md](docs/ACCURACY.md).

## Run it

### Android
Requirements: Android Studio (AGP 9), a phone with Gemini Nano through AICore (tested on Galaxy S26). On other phones
the app still runs; Nano questions are then marked "not checked on device" (or go to the cloud if the site allows it).

1. Create a Firebase project, enable **Firebase AI Logic** (Gemini Developer API), add an Android app with package
   `com.lrlr.digphotocheck`, and put its `google-services.json` in `android/app/`.
2. Enable **App Check**. Debug builds use the debug provider: run once, copy the secret logged by
   `DebugAppCheckProvider`, and add it under App Check → Apps → Manage debug tokens.
3. `cd android && ./gradlew installDebug`

### Web (desktop Chrome)
```bash
cd web
cp .env.example .env.local   # Firebase web config; App Check reCAPTCHA v3 site key, or a registered debug token
npm install
npm run dev
```
Chrome's built-in Gemini Nano is used when the browser provides it; otherwise the recheck uses the cloud (only for
sites that allowed it).

## Repository layout
```
android/  Kotlin, Jetpack Compose, CameraX, ML Kit text recognition, Firebase AI Logic (+ on-device)
  check/    hybrid model calls, prompts, site-guide writer
  vision/   board OCR, scale detector, quality, colour check (pure Kotlin, unit-tested)
  data/     photo register, site guide and project rules, export
  ui/       camera, register, result, before-moving-on, settings
  src/debug/ measurement tools used for docs/ACCURACY.md (debug builds only)
web/      Vite, Firebase JS SDK (AI Logic + App Check), zip.js
docs/     accuracy report
```

## Built during the hackathon
Everything in this repository was written during the submission period (first commit 2026-11-18); the scale detector
and image-quality rules are Kotlin ports of Python prototypes written in the same period. No pre-existing project code
was reused. Third-party libraries are listed in the build files (Firebase, AndroidX/Compose, CameraX, ML Kit text
recognition, zip.js). `vision/LineSegments.kt` is a Kotlin port of OpenCV's LSD line-segment detector (Apache-2.0); see
[NOTICE](NOTICE).

**AI assistance:** the code, tests and measurements were produced with an AI coding agent (Claude Code), directed and
reviewed by the author.

## License
Apache License 2.0 — see [LICENSE](LICENSE).
