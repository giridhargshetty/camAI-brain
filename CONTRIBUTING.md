# Contributing to CamLink

Thanks for helping. The most useful contributions right now:

1. **Camera reports.** Try CamLink with your camera and file a
   [compatibility report](../../issues/new?template=camera_report.yml). Each report fills in the
   "Tested cameras" table in the README.
2. **Bug reports** with the crash text from the app ([bug report](../../issues/new?template=bug_report.yml)).
3. **Code:** fixes, other Nikon models, new styles, better scene analysis.

## Build
Requirements:
- JDK 17
- Android SDK: set `sdk.dir` in `local.properties`, or `ANDROID_HOME`

```
./gradlew :core:test          # unit tests, no phone or camera needed
./gradlew :app:assembleDebug  # app/build/outputs/apk/debug/app-debug.apk
```

Your local build is signed with your own debug key. Uninstall the official app before installing it.

## Where things live
- **`core/`:** pure Kotlin, tested on the JVM.
  - PTP/USB protocol: `ptp/`
  - Camera control: `camera/`
  - Exposure maths: `exposure/`
  - Styles, Auto advisor and focus guidance: `presets/`
- **`app/`:** Android.
  - USB connection
  - MediaPipe analysis
  - Storage, updates
  - Compose UI

Put logic in `core/` whenever possible, with a unit test. Camera behaviour that hasn't been checked
on real hardware should say so in a comment.

### Adding or changing a style
Styles are in `core/src/main/kotlin/com/camlink/core/presets/Presets.kt`. Explain the photographic
reason for each number in the pull request: shutter floor, ISO cap, target brightness.
`StylesTest` checks the basics.

### Supporting another camera
Property and operation codes come from the PTP standard and Nikon's vendor extension.
[libgphoto2](https://github.com/gphoto/libgphoto2/tree/master/camlibs/ptp2) is the best public
reference for them. Note which codes you confirmed on real hardware.

## Pull requests
- One topic per pull request, with a clear title. Commit titles become the release notes.
- `./gradlew :core:test` must pass.
- Every push to `main` publishes a release, so `main` must always be releasable.

## Conduct
Be kind and constructive. Photos in issues and pull requests must be yours to share, and
people in them must have agreed.
