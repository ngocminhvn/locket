<div align="center">

# 💛 Locket for Android

**An open-source, unofficial native Android client for Locket Camera.**

Built with Kotlin, Jetpack Compose and Rust.

[![Download APK](https://img.shields.io/badge/Download-APK-FFB703?style=for-the-badge&logo=android&logoColor=black)](https://ngocminhvn.github.io/locket/)

[![Build](https://github.com/ngocminhvn/locket/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/ngocminhvn/locket/actions/workflows/build.yml)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/ngocminhvn/locket)
[![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Rust](https://img.shields.io/badge/Rust-000000?logo=rust&logoColor=white)](https://www.rust-lang.org/)
[![License](https://img.shields.io/badge/License-GPL--3.0--only-blue)](LICENSE)

[Download](https://ngocminhvn.github.io/locket/) · [Features](#features) · [Build from source](#build-from-source) · [Report a bug](https://github.com/ngocminhvn/locket/issues)

</div>

---

## About

Locket for Android is an independently developed client focused on a native Android experience, responsive interactions, practical customization and efficient media handling.

It connects to the existing Locket service using an existing account. It is not an independent social network, does not provide its own account registration, and is not affiliated with or endorsed by Locket Camera.

## Download

Get the latest available APK directly from the [download page](https://ngocminhvn.github.io/locket/). No GitHub account or ZIP extraction is required.

| Channel | Version format | Intended use |
| --- | --- | --- |
| Release | `1.0.<build>R` | Regular use |
| Dev | `1.0.<build>dev` | Early access to changes |

Requires Android 8.0 (API 26) or newer.

### In-app updates

Open Mod Center and find **App version**:

- Tap to check for a Release update.
- Long-press to check for a Dev update.
- On entering the authenticated app, a silent Release check runs once per activity composition. No automatic download or periodic background update check.

Both published channels use the same package ID and persistent signing certificate. Updates are checked for version, integrity and APK signature before installation. An older version cannot replace a newer installed build through the updater.

A successful verification-only workflow does not publish an APK.

## Features

### Camera and media

- Native CameraX photo and video capture, front/rear camera switching, zoom, tap-to-focus and exposure controls.
- Immediate captured-photo review, with background image preparation and replacement by the decoded upload preview.
- Preserve eligible original image bytes; use adaptive WebP encoding when processing is needed.
- Gallery import, original photo export, caption editing and recipient selection.
- Pause the camera while browsing Rollcall.

### Moments and memories

- Vertical photo feed, three-column photo grid and friend/self filters.
- Photo and video viewing, zoom, reactions, replies and moment sharing.
- Calendar-based memories, streaks, birthdays and Rewind export.
- Rollcall browsing and caption overlays, including decorative, weather, location and music styles.

### Friends and messaging

- Username search, QR invitations, incoming and outgoing friend requests.
- Full-screen friends management, direct conversations and group chats.
- Moment-linked messages, group recipient selection and notification settings.
- Firestore realtime synchronization where supported, with FCM push support when configured.

### Home-screen widgets

- Display recent moments, captions and sender avatars on the Android home screen.
- Widget appearance and recipient configuration.
- Manual refresh and push-triggered updates when configured, with background refresh policies intended to limit unnecessary work.

### Interface and customization

- Jetpack Compose and Material 3 Expressive UI.
- Liquid Glass navigation, dark surfaces, configurable camera appearance and font preferences.
- Shared avatar fallbacks and consistent caption presentation across the app and widgets.
- Mod Center with camera settings, streak recovery and update controls.
- Expandable failure notifications with retry and copyable diagnostic details where available.

Availability of features that depend on the Locket service may change. Not every feature of the official client is implemented or verified.

## Architecture

The app uses Kotlin for Android UI, lifecycle, networking, local storage and media. Rust handles selected parsing, validation and business logic through JNI; it does not replace CameraX or the Android UI stack.

| Area | Technology |
| --- | --- |
| UI | Jetpack Compose, Material 3 Expressive, Liquid Glass |
| Camera | CameraX |
| Video | AndroidX Media3 |
| Native core | Rust, JNI |
| Local data | Room, SQLite |
| Image loading | Coil |
| Networking | OkHttp, Gson, gRPC |
| Realtime and push | Firestore Listen, Firebase Cloud Messaging |
| Release optimization | R8, resource shrinking, startup baseline profile |
| Distribution | GitHub Actions, GitHub Pages |

Performance-oriented design includes cache-first loading, bounded image prefetch, local history pagination, lifecycle-owned realtime subscriptions and durable media uploads. These are implementation choices, not claims of measured speed or battery improvements.

### Project structure

```text
app/
  src/main/        Android application, UI, API, storage and widgets
rust-core/         Native parsing and business logic
scripts/           Android native build and APK publication helpers
.github/workflows/ Manual build and verification workflow
AGENT.md           Development and architecture guidelines
LICENSE            Project license
```

## Build from source

### Requirements

- JDK 17
- Android SDK with compile SDK 37.1 and Build Tools 36.0.0
- Android NDK 27.2.12479018
- Rust toolchain and cargo-ndk
- Gradle wrapper included in the repository

```bash
git clone https://github.com/ngocminhvn/locket.git
cd locket

rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android
cargo install cargo-ndk

./scripts/build-rust-android.sh
./gradlew assembleDebug
```

Set `JAVA_HOME`, `ANDROID_HOME` and the appropriate NDK environment before building.

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`.

Firebase messaging requires a valid, authorized Firebase configuration. Local builds without one use the push-disabled source set. A locally signed APK may not be installable over the distributed APK because the signing certificates differ.

### GitHub Actions

Use the [manual build workflow](https://github.com/ngocminhvn/locket/actions/workflows/build.yml):

| Option | Result |
| --- | --- |
| Release unchecked | Signed Dev APK |
| Release checked | Signed Release APK |
| Verify only | Compilation and packaging verification, without publication |

Ordinary source commits do not automatically trigger APK builds. Published builds retain the project's established signing certificate and are distributed through GitHub Pages.

## Contributing

Bug reports and pull requests are welcome. Read [AGENT.md](AGENT.md) before changing the architecture or build process.

When reporting an issue, include the app version, Android version, device model, steps to reproduce, and relevant diagnostics. Remove access tokens, personal information and credentials from logs.

## Privacy and compatibility

The app communicates with Locket's existing backend and uses local storage for cached content. An existing Locket account is required. Third-party service changes can affect login, synchronization, messaging and uploads. Never share authentication credentials or private diagnostic data in public issues.

## License

The project's own source code, to the extent the project has the rights to license it, is licensed under **GNU General Public License v3.0 only (GPL-3.0-only)**. See [LICENSE](LICENSE) for the unmodified GPL text and [NOTICE](NOTICE) for copyright, source attribution and additional terms.

Redistribution and modification are permitted under the GPL's conditions, including preservation of applicable notices and provision of corresponding source code when distributing covered binaries.

Earlier versions released under Apache-2.0 remain available under their original license; previously granted rights are not revoked. Third-party dependencies, fonts and assets retain their respective licenses. No rights to Locket trademarks, proprietary assets or services are granted by this license.

## Topics

[`locket`](https://github.com/topics/locket) · [`locket-camera`](https://github.com/topics/locket-camera) · [`locket-widget`](https://github.com/topics/locket-widget) · [`android`](https://github.com/topics/android) · [`android-app`](https://github.com/topics/android-app) · [`kotlin`](https://github.com/topics/kotlin) · [`rust`](https://github.com/topics/rust) · [`jni`](https://github.com/topics/jni) · [`jetpack-compose`](https://github.com/topics/jetpack-compose) · [`material3`](https://github.com/topics/material3) · [`camerax`](https://github.com/topics/camerax) · [`firebase`](https://github.com/topics/firebase) · [`firestore`](https://github.com/topics/firestore) · [`room-database`](https://github.com/topics/room-database) · [`open-source`](https://github.com/topics/open-source) · [`unofficial-client`](https://github.com/topics/unofficial-client) · [`gpl-3`](https://github.com/topics/gpl-3)

---

<div align="center">

Made for Android · Open source · Unofficial client

[ngocminhvn](https://github.com/ngocminhvn)

</div>
