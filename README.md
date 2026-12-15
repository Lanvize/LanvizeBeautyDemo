# Lanvize Beauty

*English | [中文](README.zh.md)*

An Android reference demo for the **QuickVO Beauty SDK**, built with Jetpack Compose. It shows how to
integrate real-time camera beauty, static photo editing and local video beauty on top of the SDK, and is
intended as sample code for developers who want to adopt the SDK.

> The QuickVO Beauty SDK is a third-party, closed-source dependency pulled from JitPack. You need your
> own `AppId` and beauty certificate to run the beauty features. Without valid credentials the app still
> runs, but only the original (un-beautified) frames are shown.

## Features

- **Home**: launcher with capability grid and deep links into the matching camera beauty panel.
- **Beauty camera**: real-time Camera2 preview with a self-rendered GL surface and a full beauty panel.
- **Photo editor**: pick an image via the system Photo Picker, apply beauty/makeup/filters/stickers, then save.
- **Video beauty**: pick a local video, loop preview with A/V sync, apply the same beauty panel, then export.
- Covers the eight SDK capabilities: Face, Makeup, Style makeup, Filter, Effects, Color grading,
  Virtual background and Sticker.
- **i18n**: English and Simplified Chinese UI (`values` / `values-zh-rCN`), with an in-app language switch on the home page; manual selection wins, otherwise the system locale is followed.
- Optional in-app update check.

## Prerequisites

- Android Studio (latest stable) with JDK 11+
- A physical Android device (recommended) running Android 7.0 (API 24) or above
- A QuickVO Beauty SDK `AppId` and beauty certificate

## Quick Start

### 1. Obtain SDK credentials

Get your `AppId` and beauty certificate from the QuickVO console / your SDK provider.

### 2. Configure `local.properties`

Create `local.properties` in the project root
(the file is git-ignored) and fill in your credentials:

```properties
SDK_APP_ID=<your app id>
SDK_BEAUTY_CERT=<your beauty certificate>
```

The build fails fast if `SDK_APP_ID` or `SDK_BEAUTY_CERT` is missing (see [app/build.gradle](app/build.gradle)).

### 3. Build & run

```bash
./gradlew assembleDebug
```

Or open the project in Android Studio, connect your device and hit Run.

## SDK integration at a glance

Maven coordinates currently used by this demo (see [app/build.gradle](app/build.gradle)):

```gradle
implementation("com.github.quickvo:QuickBase:1.3.1")
implementation("com.github.quickvo:QuickBeauty:1.2.20")
```

The integration surface is intentionally small; these are the files to read first:

- [`BeautyManager`](app/src/main/java/com/lanvize/beauty/beauty/BeautyManager.kt) — thin SDK facade:
  engine creation, certificate auth, global beauty toggle, and access to every sub-capability.
  Initialization order: `QuickCore.instance.create(CoreConfig(appId)) -> getService(BeautyService) ->
  init(certificate) -> setBeautyEnable(true)`.
- [`BeautyConfig`](app/src/main/java/com/lanvize/beauty/beauty/BeautyConfig.kt) — the panel data model
  that maps UI options to SDK enums; the best single file to understand what the SDK offers.
- Real-time frames (camera): Camera2 `Image` -> `beautyService.imageToI420(...)` ->
  `beautyService.processI420(...)` -> rendered on a `GLSurfaceView`. See the
  [`render/`](app/src/main/java/com/lanvize/beauty/render) package.
- Static images (photo editor): `beautyService.processBitmap(bitmap)`.
- Local video (video editor): decode → per-frame `processI420` → GL preview / re-encode export
  (`VideoBeautyDecoder`, `VideoAudioPlayer`).

## Project structure

```
app/src/main/java/com/lanvize/beauty/
├── beauty/          # SDK facade + config (BeautyManager, BeautyConfig)
├── render/          # Camera2 / video decode + GL rendering pipeline
├── ui/
│   ├── home/        # Home launcher
│   ├── camera/      # Real-time beauty camera
│   ├── editor/      # Photo editor + video editor
│   ├── beauty/      # Shared beauty panel
│   └── nav/         # Navigation host
└── update/          # Optional in-app update module
```

## Tech stack

Kotlin, Jetpack Compose (Material 3), Navigation Compose, Camera2 + OpenGL ES, MediaCodec,
Coil, OkHttp.

## Notes

- The repository includes a throwaway **demo signing key** under `keystore/` for convenience so the
  project builds out of the box. Do **not** reuse it to sign an officially distributed APK — generate
  your own release key for that.
- `release` builds are configured for demo simplicity (no minification, demo signing). Harden them
  before shipping a real app.

## License

Released under the [MIT License](LICENSE). The QuickVO Beauty SDK itself is proprietary and governed by
its own license terms.
