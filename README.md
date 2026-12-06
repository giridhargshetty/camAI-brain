# CamLink

![CamLink: your Nikon DSLR, with an AI brain](docs/social-preview.png)

**Android app that controls a Nikon DSLR over USB and sets the camera up for the photo you want.**

[![Build and release](https://github.com/giridhargshetty/camAI-brain/actions/workflows/release.yml/badge.svg)](https://github.com/giridhargshetty/camAI-brain/actions/workflows/release.yml)
[![Latest release](https://img.shields.io/github/v/release/giridhargshetty/camAI-brain?label=download)](https://github.com/giridhargshetty/camAI-brain/releases/latest)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84)
![License: MIT](https://img.shields.io/badge/license-MIT-blue)

Choose a style (headshot, golden hour, bridal, landscape, sports, night city and more). CamLink
reads the light through the lens and sets aperture, shutter, ISO, white balance, focus and release
mode for that look. After every shot it imports the photo, analyses the face and background
on-device, and fine-tunes the settings for the next one.

| | |
|---|---|
| **Camera** | Nikon D5600 (tested target). Other Nikon DSLRs that speak PTP over USB should mostly work. |
| **Phone** | Android 10 or newer with USB-OTG |
| **Connection** | USB-OTG cable. No Wi-Fi or Bluetooth needed. |
| **Processing** | Fully on-device: no account, no cloud, no internet except update checks |

## Features
- **Auto style.** A test shot picks the best style, sets the camera, and explains how to get better light.
- **29 shooting styles** in six groups, plus your own styles built from any example photo.
- **Skin tone setting** (light / medium / deep), so faces look natural, not dull or washed out.
- **Through-the-lens metering.** Uses the camera's meter or a test shot, then plans exposure for the chosen look.
- **Shot-by-shot tuning.** Each imported photo is measured, and the next shot is corrected.
- **Face and background analysis** with Google MediaPipe: skin-only face exposure, backlight and light-direction advice.
- **Lens check.** Warns when your lens can't reach the look (focal length, background blur) and by how much.
- **Guided camera setup.** Pop-ups for what only you can change (mode dial, zoom, flash, Picture Control), ticked off live.
- **Photo browser** for the memory card and the phone, with **RAW** / **FINE** tags. Download either file or both.
- **In-app updates** from this repository's releases.
- **Crash reporting** you can copy and send.

## Tested cameras
| Camera | Status | Notes |
|---|---|---|
| Nikon D5600 | 🟡 In testing | Connects, shows settings, imports photos, browses the card. Metering, Auto and focus guidance are being checked. |
| Other Nikon DSLRs | ❔ Unknown | Likely to work: same Nikon USB protocol. Please [report your camera](../../issues/new?template=camera_report.yml). |
| Canon, Sony, Fujifilm | ❌ Not supported | They use different vendor extensions. |

## Download
Get the latest `CamLink-build-N.apk` from **[Releases](https://github.com/giridhargshetty/camAI-brain/releases/latest)**.
Open it on your phone and allow "install unknown apps".

> **Coming from build 16 or earlier?** From build 17, releases use a new private signing key.
> Uninstall CamLink once, then install the latest release. Updates install normally after that.
After that, the app offers new versions itself.

## Connect the camera
1. Install the APK (see Download).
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

## Auto: let the test shot choose
Tap **Take test shot** on the ✨ Auto card at the top of the menu. Without a camera, tap
**From a photo** and pick a photo taken in the same light.

**What the app reads from the test shot:**
- **Light level** (EV): from bright sun down to night.
- **Faces:** how many, and how much of the frame they fill. This separates headshot, full-length, couple, group and environmental.
- **Backlight:** background brightness compared with the face.
- **Colour of the light:** golden hour, cool shade, or orange indoor bulbs.
- **Brightness of the sky,** and blown-out areas.

**What you get:**
- **Best style:** the best match and the reason, plus up to three alternatives.
- **Camera set from the same shot:** tapping a style configures the camera immediately, with no second test shot.
- **Light advice:** for example, "harsh direct sun: move into open shade", or "place the person 1–2 m from
  the window at 45°". It also covers light direction on the face, and golden or cool light.

**The test shot is auto-exposed.** In M mode the app first tries to switch the camera to P (auto
exposure) for the test shot, then back to M. The D5600's mode dial is physical, so that is
normally refused. In that case the app does what Auto would: it moves shutter speed and ISO until
the camera's own light meter reads zero, then fires.
- **Why:** a correctly exposed test shot has no blown-out or black areas, so the measurement is accurate.
- **Meter direction:** it is learned from the camera. If a correction moves the meter the wrong way,
  the app reverses it and remembers.
- **Measure light without a photo:** this only uses the camera meter after that direction has been confirmed.

**Shortcut:** while the style menu is open, any photo taken with the camera's own shutter button
is treated as the test shot. You get the same suggestions.

If the test shot comes out almost black or white, the app changes the shutter speed and shoots again
(M mode, at most twice).

These are rules of thumb, not a trained scene classifier. That is why alternatives are always shown.

## Focus points
The D5600 doesn't let apps move its viewfinder focus point over USB. Instead, every style's camera
pop-up has a **Focus** item: which AF-area mode to use, and where to put the point. You tick it once it's set.

| Styles | AF-area mode | Where to put the point |
|---|---|---|
| Portraits | Single-point | Nearer eye |
| Couple | Single-point | Eye of the nearer person |
| Group | Single-point | A face in the front row, a third of the way in |
| Kids, sports, pets | 3D-tracking + AF-C | Start on the face, keep half-pressing |
| Stage | Dynamic-area | On the performer |
| Landscape, architecture, sunset | Single-point | A third of the way into the scene |
| Street | Auto-area | — |
| Food, flowers, product | Single-point | The key detail |
| Night city | Manual focus | Live View, zoomed in on a bright light |

**When a photo suggests a change,** the Focus item is unticked, the pop-up comes back with the reason,
and the same note appears under the photo. Two things trigger it:
- **Missed focus:** something else in the photo is much sharper than the face. This is only checked
  for styles that use the widest aperture, where a miss is visible.
- **Subject moved:** the face moved to another part of the frame, so the point should move with it.
  If the face is outside the area the focus points cover, the app says so.

Missed-focus detection compares edge detail within the photo, so it can be fooled. A smooth face in
front of busy, textured foliage that is also in focus is the classic case.

## How the styles are tuned
Each style's exposure is set so faces and scenes land where photographers normally put them:
- **Skin.** By default, skin is exposed for medium skin, about ⅔ stop above middle grey.
  Choose **Skin tone** on the shoot screen: *Light* adds ⅓ stop, *Deep* takes off ⅔ stop. This
  follows the Zone System: light skin sits about one stop over middle grey, deep skin at or below it.
- **Shutter speed floors** guard against blur from movement:
  - posing portrait: 1/125–1/250 s;
  - kids: 1/500 s;
  - running pets and sports: 1/1000 s;
  - handheld sunset at wide angle: 1/20 s (the kit lens has vibration reduction).
- **ISO limits.** The D5600 stays usable up to **ISO 6400**, so action and low-light styles may go that
  high: a sharp, slightly grainy shot beats a blurred one. Landscape, sunset, product and night city
  stay at ISO 100–400 for clean detail.
- **Aperture.**
  - **f/8 for scenery and groups:** sharpest on the kit lens, before diffraction softens a 24 MP DX sensor.
  - **Widest available for portraits:** the most background blur the lens allows.
- **Flash styles** never go faster than **1/200 s**, the D5600's flash sync speed.
- **White balance.**
  - **Daylight** for sunsets, so Auto doesn't neutralise the warm colours.
  - **Cloudy** for golden-hour and backlit portraits, to keep skin warm.
- **Highlight protection.** Bridal, low-key, sunset and landscape styles refuse to brighten a shot
  that is already blowing out (gold jewellery, white fabric, skies).

## Styles
| Group | Styles |
|---|---|
| **Portraits** | Outdoor model · Indoor model · Golden hour portrait · Close-up headshot · Full-length fashion · Bridal & traditional wear · Couple portrait · Backlit rim light · High-key · Low-key dramatic · Black & white portrait · Environmental portrait |
| **People & groups** | Group photo · Silhouette |
| **Landscape & travel** | Landscape · Sunset · Architecture · Street & travel · Beach & snow |
| **Action & movement** | Kids · Sports · Pets · Stage & events |
| **Night & low light** | Party lights · Night portrait · Night city (tripod) |
| **Close-up, food & products** | Food · Flowers · Product |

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

## Releases and updates
Every push to `main` starts the GitHub Actions workflow (`.github/workflows/release.yml`). It runs
the tests, builds the APK, and publishes it as a release tagged `build-N`.

The app checks for a newer release when it opens. It also checks when you tap ⋮ → **Check for updates**.
1. When there is a newer release, the app shows the release notes. Tap **Update**.
2. The first time, Android asks you to allow "Install unknown apps" for CamLink. The update
   continues when you come back.
3. Android then shows its own "Update CamLink?" confirmation. Apps can't skip this the first time.
   Later updates may install without it.

Releases are signed with a private key held in GitHub Actions secrets, never in the repository.
Before publishing, the workflow checks the APK's certificate against `keystore/release-cert-sha256.txt`.
See `keystore/README.md`.
- **Public repo:** no setup needed.
- **Private repo:** tap ⋮ → Check for updates → **Add a token**. Use a fine-grained GitHub token
  with read-only *Contents* access to this repo only. The token is stored only on the phone.

## Repository details
Each release also updates this repository's description, website link and topics from
`.github/repo-details.json`. Edit that file to change them.

GitHub's built-in workflow token isn't allowed to edit repository settings, so this step needs a secret:
1. Create a [fine-grained token](https://github.com/settings/personal-access-tokens/new):
   - **Repository access:** only `camAI-brain`.
   - **Permissions:** *Administration: Read and write*. Nothing else is needed.
2. In the repo, go to **Settings → Secrets and variables → Actions → New repository secret**.
   Name it `REPO_ADMIN_TOKEN` and paste the token as its value.

Without the secret, releases still publish normally; only the description and topics step is skipped.
The release notes list every commit since the previous release.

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
./gradlew :core:test          # 50 unit tests: PTP protocol, exposure maths, styles, checklist, lens checks, face/background analysis
./gradlew :app:assembleDebug  # needs the Android SDK (set sdk.dir in local.properties)
```

## Project layout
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

## Contributing
Camera reports, bug reports and pull requests are welcome; see [CONTRIBUTING.md](CONTRIBUTING.md).

## Licence
MIT, see [LICENSE](LICENSE). The bundled MediaPipe models are Apache 2.0.
