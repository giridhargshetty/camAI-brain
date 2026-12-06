# CamLink: Android control app for the Nikon D5600

Choose a photo style. CamLink takes a test shot through the lens, measures the light, sets the
camera to suit that style, then imports every photo you take and fine-tunes the settings for the next one.

## Install
1. Copy `CamLink-debug.apk` to your Android phone (Android 10 or newer) and open it. Allow "install unknown apps".
2. Connect the camera to the phone with a **USB-OTG cable**:
   - the camera's Micro-USB port needs a Micro-USB-to-USB-C (or Micro-USB) **OTG** cable;
   - a plain charging cable will not work.
3. Switch the camera on. Android asks "Open CamLink?": tap OK (tick "always").

## Use
1. **Pick a style.** Long-press a card to give it your own sample photo, or tap **Match my own photo**
   to copy the look of any photo on your phone.
2. Turn the camera's mode dial to **M**, so the app controls aperture, shutter and ISO.
   In A mode it can only set aperture and exposure compensation.
3. Tap **Measure light**. The camera takes one test shot; the app calculates and applies the settings.
4. Shoot normally with the camera's shutter button. Each JPEG is imported to `Pictures/CamLink`
   and analysed, and the settings are adjusted for the next shot.
   Shoot **RAW+JPEG** (RAW+F); RAW-only works only in M mode.

## Styles in the menu
There are 20 built-in styles in five groups:
- **People:** outdoor model, indoor model, golden hour portrait, group photo, silhouette
- **Landscape & travel:** landscape, sunset, architecture, street & travel, beach & snow
- **Action & movement:** kids, sports, pets, stage & events
- **Night & low light:** party lights, night portrait, night city (tripod)
- **Close-up, food & products:** food, flowers, product

**My styles.** Tap **Match my own photo** and pick one of your example photos. The app copies its
look: brightness, aperture, shutter, zoom and flash. Tap **Save to My styles** to keep it in the
menu with your photo as the card image. Long-press a saved style to delete it.

## Photos
Tap **Photos** at the top. You get two tabs:
- **On camera:** every photo on the memory card, newest first. It loads as it reads the card.
- **On phone:** the photos CamLink has saved on the phone.

Each photo has tags at the top right: **RAW** (the .NEF file) and/or **FINE** (the .JPG file).
A ✓ means it is already on the phone.

- **One photo:** tap it for a bigger preview. Then download the FINE file, the RAW file, or both.
- **Many photos:** **Save all…** downloads everything that isn't on the phone yet.
- **Where files go:** JPEGs go to Pictures/CamLink. RAW files go there too, or to Download/CamLink
  if the phone won't put NEF files under Pictures.

Note: the FINE tag means "the JPEG". If the camera's image quality is set to NORMAL or BASIC,
the tag still says FINE.

## Updates from GitHub
Every push to `main` starts the GitHub Actions workflow (`.github/workflows/release.yml`). It runs
the tests, builds the APK, and publishes it as a release tagged `build-N`.

The app checks for a newer release when it opens. It also checks when you tap ⋮ → **Check for updates**.
1. When there is a newer release, the app shows the release notes. Tap **Update**.
2. The first time, Android asks you to allow "Install unknown apps" for CamLink. The update
   continues when you come back.
3. Android then shows its own "Update CamLink?" confirmation. Apps can't skip this the first time.
   Later updates may install without it.

All builds are signed with `keystore/camlink.keystore`, so updates install over each other.
See `keystore/README.md` for what keeping that key in the repo means.
- **Public repo:** no setup needed.
- **Private repo:** tap ⋮ → Check for updates → **Add a token**. Use a fine-grained GitHub token
  with read-only *Contents* access to this repo only. The token is stored only on the phone.

## If the app closes
The next time you open it, CamLink shows what it was doing and the error. Tap **Copy** and send it.
- If the crash happened inside face and background detection, that feature is switched off
  automatically. You can turn it back on in the Shoot screen.
- Errors the app can recover from appear in a red banner instead of closing it.

## Things only you can do: the app asks in a pop-up
When you pick a style, a **"Do this on the camera"** pop-up lists what to change.

| Item | How the app checks it |
|---|---|
| Mode dial on M | read live from the camera |
| Zoom (e.g. "Zoom to 55mm") | read live from the camera; if unavailable, from the last photo's EXIF |
| Flash up or down | read live (Nikon flash-open property); if unavailable, from EXIF |
| Release mode (single or burst) | the app **sets this itself**; it only asks if the camera refuses |
| Picture Control | can't be read back, so you tap **Done** |

Ticks update as you make the changes. The pop-up comes back if something new needs doing,
for example if you zoom out again.

**Lens check.** The app reads the attached lens (focal range and widest aperture). It warns when the
look needs more than the lens can give, for example:
- an f/1.8 reference photo: how many stops of light you lose, and roughly what share of the background blur you'll get;
- a reference shot with a longer or wider lens than yours.

**Quick metering.** In M mode, "Measure light" first tries the camera's own light meter (no photo
needed). Otherwise it takes a test shot. "Use a test shot instead" is the most accurate option.

## Face and background detection (MediaPipe, on-device)
Every imported photo is analysed with two Google MediaPipe models bundled in the app
(Apache 2.0 licence, see `app/src/main/assets/models/README.txt`):
- **Face Landmarker** finds the face, and the nose line that splits it into left and right halves.
- **Multiclass selfie segmenter** labels every pixel: face skin, hair, body skin, clothes, accessories, background.

What this gives you:
- **Face brightness from skin only.** Hair, eyes and background no longer skew the exposure.
- **Backlight detection.** When the background is 1 stop or more brighter than the face, the app
  exposes for the face, accepts the bright sky, and suggests a reflector or fill flash.
- **Light direction.** The two halves of the face are compared: strong, gentle or flat light, from
  which side of the frame, and what to do about it.
- **Overlay.** The last-photo preview shows the measured face box and nose line, so you can see what was measured.

If the models fail to load, the app falls back to Android's basic face detector.
The segmenter was trained on selfie-distance portraits, so expect it to be less reliable for small,
distant full-body subjects.

## Build
```
./gradlew :core:test          # 34 unit tests: PTP protocol, exposure maths, styles, checklist, lens checks, face/background analysis
./gradlew :app:assembleDebug  # needs the Android SDK (set sdk.dir in local.properties)
```

## Layout
- `core/`: pure Kotlin; testable without a phone or camera
  - `ptp/`: PTP-over-USB protocol (containers, datasets, Nikon events)
  - `camera/`: camera control (read and set settings, events, downloads)
  - `exposure/`: EV maths and shutter/ISO allocation
  - `rules/`: per-shot correction engine
  - `presets/`: styles and the style-to-settings planner
- `app/`: Android
  - USB host connection
  - face detection and brightness analysis
  - saving to the gallery
  - Compose UI
