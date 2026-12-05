<div align="center">

# 💛 Locket for Android

**An open-source, unofficial native Android client for Locket Camera.**

Built with Kotlin, Jetpack Compose and Rust.

[![Download APK](https://img.shields.io/badge/Download-APK-FFB703?style=for-the-badge&logo=android&logoColor=black)](https://ngocminhvn.github.io/locket-app/)

[![Build](https://github.com/ngocminhvn/locket-app/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/ngocminhvn/locket-app/actions/workflows/build.yml)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/ngocminhvn/locket-app)
[![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Rust](https://img.shields.io/badge/Rust-000000?logo=rust&logoColor=white)](https://www.rust-lang.org/)
[![License](https://img.shields.io/badge/License-GPL--3.0--only-blue)](LICENSE)

[Download](https://ngocminhvn.github.io/locket-app/) · [Features](#features) · [Build from source](#build-from-source) · [Report a bug](https://github.com/ngocminhvn/locket-app/issues)

</div>

---

## About

An independent native Android client for the existing Locket service. Sign in with an existing Locket account; registration is not supported. Android 8.0+ (API 26).

## Download

[Download the latest APK](https://ngocminhvn.github.io/locket-app/) — no personal Firebase or Cloudflare setup is needed for the distributed APK.

| Channel | Version | Check in Mod Center |
| --- | --- | --- |
| Release | `1.0.<build>R` | Tap the app version |
| Dev | `1.0.<build>dev` | Long-press the app version |

Automatic update checks are Release-only. Dev and Release use the same repository signing certificate. The updater pins the actual repository release certificate, checks package/version and download SHA-256, and leaves final signature enforcement to Android. Older builds using runtime certificate comparison may need one manual update with the same repository signing key. If you installed a build that checks the former /locket/ Pages URL, download and install a current signed APK over it once to migrate the updater.

## Features

- CameraX photo/video capture, instant preview, adaptive WebP and gallery import.
- Moments, photo grid, captions, reactions, memories, Rollcall and Rewind.
- Friends, group chats, Firestore realtime and configurable home-screen widgets.
- Liquid Glass navigation, Mod Center, camera settings and font customization.
- Kotlin + Rust/JNI, Room/SQLite, Coil, Media3, R8 and baseline profile.

## Build from source

Install JDK 17, Android SDK 37.1, Build Tools 36.0.0, NDK 27.2.12479018, Rust and cargo-ndk. Set `JAVA_HOME`, `ANDROID_HOME` and `ANDROID_NDK_HOME` for your installation.

```bash
git clone https://github.com/ngocminhvn/locket-app.git
cd locket-app

cargo install cargo-ndk
./scripts/build-rust-android.sh
./gradlew assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`.

### Configuration

| Component | Required? |
| --- | --- |
| Existing Locket account | Yes, to use the Locket service |
| Your own Firebase project | Optional for local builds; required for configured FCM |
| Cloudflare Worker | Optional, for scheduled widget-refresh signals |
| GitHub Pages | Optional, for hosting APKs and in-app updates |

Login, media, friends and Firestore realtime use the existing Locket backend. Creating your own Firebase project does not replace that backend. Local builds without Firebase configuration use the push-disabled source set; manual widget refresh remains available.

### Firebase (original push configuration)

The default build targets the original Locket project so the original sender can deliver chat and moment pushes:

1. The committed `app/google-services.json` belongs to project `locket-4252a` (sender `641029076083`) and contains client entries for `com.locket.Locket` and `com.locket.app`. CI validates this file; replace it only if you use your own project.
2. The default `applicationId` is `com.locket.app`. Build the original identity with `LOCKET_APPLICATION_ID=com.locket.Locket ./gradlew assembleRelease`; the config already has a client entry for both.
3. FIS signs requests with the installed package name, so the original project rejects a renamed package even with the right certificate. When `--fis-package com.locket.Locket` is passed, SignatureKiller rewrites only the FIS `X-Android-Package` header; the certificate header keeps the spoofed original cert. This is what lets a different `applicationId` keep receiving pushes from the original sender.
4. CI patches the signed APK with SignatureKiller (`scripts/sigkiller`) so Firebase Installations sees the original certificate, then re-signs with the persistent repository key.
5. For your own scheduled widget push setup, update the project ID and sender ID check in [PushBridge.kt](app/src/pushDev/kotlin/com/locket/app/push/PushBridge.kt) to match your Firebase project. This selects widget-topic mode instead of registering a private-project token with Locket's backend.
6. Enable Firebase Cloud Messaging HTTP v1 in the project if you will send your own widget ticks.

> **Gold-style build caveat:** the SignatureKiller APK reports the original Locket certificate at runtime but is actually signed with the repository key. It cannot coexist with, or be updated over, an app signed with a different key. The in-app updater compares certificates and may reject repository-signed updates; install a new build manually with the same key.

A private Firebase token cannot receive pushes sent by the official Locket Firebase sender. Token registration alone does not prove delivery. Do not use or request credentials for a project you do not control.

### Cloudflare (optional automatic widget refresh)

The distributed build's private widget scheduler is hosted separately; its Worker source is not included in this repository. For self-hosting, create your own Worker in [Cloudflare](https://dash.cloudflare.com/) or use an equivalent scheduler:

- Use a dedicated authorized Firebase service account with FCM send permission. Store its JSON in an encrypted Worker secret, e.g. `FCM_SERVICE_ACCOUNT`, never in the repository or APK.
- Implement OAuth 2.0 service-account authentication and send an [FCM HTTP v1 request](https://firebase.google.com/docs/cloud-messaging/send/v1-api) to your Firebase project. Send a normal-priority data-only message; do not include a notification or user data.
- Configure [Cron Triggers](https://developers.cloudflare.com/workers/configuration/cron-triggers/) for the intended 8-minute cadence (UTC): `0,8,16,24,32,40,48,56 0-22/2 * * *` and `4,12,20,28,36,44,52 1-23/2 * * *`. Disable public Worker routes if not needed.

FCM message body:

```json
{
  "message": {
    "topic": "widget-refresh",
    "data": { "type": "widget-refresh" },
    "android": {
      "priority": "NORMAL",
      "collapse_key": "widget-refresh",
      "ttl": "480s"
    }
  }
}
```

The app subscribes only with an active account and at least one widget, in the configured private-project mode. Automatic refresh checks screen state; manual refresh is independent. Android may delay FCM delivery under Doze or OEM restrictions. This private scheduler is separate from the default `com.locket.app` build, which receives official Locket chat and moment pushes from the original sender.

### GitHub Actions and distribution

In your fork, enable Actions and add secrets under **Settings → Secrets and variables → Actions**:

| Secret | Purpose |
| --- | --- |
| `LOCKET_DEBUG_KEYSTORE_B64` | Base64 of your persistent APK signing keystore; required for signed CI builds |
| `LOCKET_ORIGIN_APK_URL` | Optional URL of the original signed Locket APK; lets SignatureKiller embed it for the native hook. Without it, CI embeds the repository-signed APK and spoofs only the Java certificate. |

The workflow validates the committed `app/google-services.json` (`locket-4252a`), builds and signs the APK with the repository key, patches it with SignatureKiller, then re-signs and verifies the result. It derives `--package` from the built APK and passes `--fis-package com.locket.Locket`, so both the default `com.locket.app` identity and `LOCKET_APPLICATION_ID=com.locket.Locket` keep FCM. CI output and a local `Locket-goldpush-...apk` are not byte-identical: CI uses the persistent repository key and, by default, does not embed the original 61 MB APK. Both report the original Locket certificate at runtime, which is what FIS/FCM needs. Set `LOCKET_ORIGIN_APK_URL` if you want CI to embed the original APK too.

The workflow expects the alias `androiddebugkey` and the configured keystore/key password. For independent distribution, use your own signing key and update the workflow's expected certificate digest, the SignatureKiller re-signing key and any publisher certificate pins to match. Do not use the upstream private key or remove signature verification. Independently signed APKs cannot update the upstream APK in place.

To host your own updates, enable **Settings → Pages → GitHub Actions** and replace the upstream repository/Pages URLs in [ModCenterSettings.kt](app/src/main/java/com/locket/app/ui/screens/ModCenterSettings.kt), [stage-pages-update.py](scripts/stage-pages-update.py), any other publisher references and README links with your own URLs.

Run [Build Locket Android APK](https://github.com/ngocminhvn/locket-app/actions/workflows/build.yml) manually:

- Release unchecked: Dev; Release checked: Release.
- Leave Verify only unchecked to publish. Verify only compiles/checks packaging without publishing an APK.
- Without Pages enabled, signed builds are available in workflow Artifacts.

## Contributing

See [AGENT.md](AGENT.md) for architecture and development rules. Report reproducible issues with the app version and device details; redact credentials and private data.

## License

The project's own licensable code is [GPL-3.0-only](LICENSE). Earlier grants and third-party licenses remain valid. This is an unofficial client, not affiliated with Locket Camera.

## Topics

[`locket`](https://github.com/topics/locket) · [`locket-camera`](https://github.com/topics/locket-camera) · [`locket-widget`](https://github.com/topics/locket-widget) · [`android`](https://github.com/topics/android) · [`android-app`](https://github.com/topics/android-app) · [`kotlin`](https://github.com/topics/kotlin) · [`rust`](https://github.com/topics/rust) · [`jni`](https://github.com/topics/jni) · [`jetpack-compose`](https://github.com/topics/jetpack-compose) · [`material3`](https://github.com/topics/material3) · [`camerax`](https://github.com/topics/camerax) · [`firebase`](https://github.com/topics/firebase) · [`firestore`](https://github.com/topics/firestore) · [`room-database`](https://github.com/topics/room-database) · [`open-source`](https://github.com/topics/open-source) · [`unofficial-client`](https://github.com/topics/unofficial-client) · [`gpl-3`](https://github.com/topics/gpl-3)
