# Experimental FCM (Release and Dev)

This experiment keeps com.locket.app and the existing 15-minute non-wakeup RTC alarm.
It does not add a persistent background connection, foreground service, or new polling loop. Existing foreground Firestore inbox Listen is reused.

## Configure

1. Register an Android app with package com.locket.app in a Firebase project you control or are authorized to use. Enable Cloud Messaging.
2. Download its real google-services.json. For a local build put it in app/google-services.json (gitignored). For CI set repository Actions secret LOCKET_FCM_CONFIG to the JSON contents. Do not use a service-account key or put private sender credentials into an APK.
3. Explicitly build Release or Dev. Config is embedded as public client configuration in the generated APK; configured builds may be published by the existing Pages workflow. Published Release CI requires the configuration secret and fails if it is missing.
4. Install and sign in with a test account, then open the app once. Do not use a production account for the initial registration experiment; backend behavior with two installations is unknown.

Without config local and optional Dev builds exclude the Firebase SDK and do not register a token. No fake or copied token is used.

## Verify
```sh
logcat -v time -s LocketPush
```
Expect "FCM token obtained", "Firebase Installation ID obtained", then "Server acknowledged token; delivery not yet verified" if the callable explicitly acknowledges the request. A successful token request is not proof of server delivery.
Send a Firebase Console test data message using authorized sender credentials to verify the client transport first. Then have a friend post a real moment without opening this app. Look for "FCM received; enqueue widget refresh" and verify the widget, including while the process is backgrounded. The app does not log tokens or message contents.

## Unknowns / limitations
- setNotificationToken fields are statically documented, not live verified; the exact success envelope and installation_id format remain unverified. Registration now uses the SDK-generated Firebase Installation ID (FID). The existing per-account hash covers FID + token, so upgrading from the old UUID causes registration again. Old server-side UUID records are not automatically deleted because their semantics are not live verified.
- Firebase sender authorization is required for delivery; a separate project may not receive pushes from Locket. A 2xx registration is insufficient evidence. Notification-only messages may be handled by Android/FCM without entering onMessageReceived.
- Logout now attempts setNotificationToken with explicit JSON null and the acknowledged FID (or SDK FID if unavailable), bounded to 3 seconds before local logout. The original Android callsite verifies the request schema, not the live server response. Local token revocation remains best effort. Verify with a dedicated account; do not rely on logout alone to remove backend registrations.
- Known Android type friend-request enqueues an authenticated inbox refresh, with notifications deduplicated against the existing foreground Firestore inbox snapshots. Unknown messages retain widget invalidation. Moment notifications with SDK notification payload can be rendered in the service. Chat notification rendering continues to use the existing realtime notifier and SDK background display. Taps route friends, chat and moments using verified Android field names; missing/unloaded IDs fall back to the relevant screen. Unsupported group and other types do not invent routes. JobScheduler may still delay refresh. SDK-rendered notifications in background may bypass the service and duplicate a local notification in some timing cases.
- Token renewal is handled when callbacks are delivered or the app is opened; no guaranteed periodic refresh of token registration.

## Regression checklist
- Test upgrade: existing UUID ACK -> new FID registration -> subsequent starts deduplicate.
- Test on a dedicated account: logout emits `Server token clear acknowledged` or `Server token clear unconfirmed`; local logout still completes even on timeout; login registers again. Never log credentials or raw payload.
- Send test push with `type=friend-request` from the authorized project; verify real pending inbox, no fabricated sender, tap opens Friends, repeated delivery does not repost while UID remains pending. Test accept/decline and re-invite.
- Use real notifications with `type=chat-message` / `conversationId`, `type=moment` or `moment-reaction` / `moment`, and verify both cold-start and warm taps. Test unsupported type and missing IDs.
- Android channel `high-priority` is configured as default; separate chat and friend channels remain. No change to 15-minute RTC alarm.
- Unit tests: `PushRouteTest`, `NotificationTokenPayloadTest`. Server-to-private-project delivery remains unverified and requires sender authorization. Do not copy another app's Firebase credentials.

## Native-project diagnostic (artifact only)

An explicit manual build marker with `[manual build request] [fcm diagnostic]` selects the diagnostic path. It never publishes to Pages and never calls or clears Locket's push registration. It preserves the application ID and signing key. Install only on a test device/account; return to a regular build afterward.

- Optional CI secret `LOCKET_NATIVE_FCM_CONFIG`: a genuine, authorized google-services.json for com.locket.app in locket-4252a (project number 641029076083). The workflow rejects a different project or package. Do not copy another app's configuration or modify the package entry.
- If the secret is absent, the build uses the existing private-project config as a control. This cannot test native project registration. Normal Dev/Release builds still use only LOCKET_FCM_CONFIG.
- Open the signed-in app once, then run `logcat -b all -d -v time -s LocketPush:V '*:S'`. The probe logs the configured project/sender, a local FID check, a forced FIS authorization refresh and a legacy SDK FCM token check. Token values and raw exception messages are never printed by this probe. The FCM SDK can return a cached token; the probe deliberately never deletes or revokes it.
- A successful FID alone does not prove server authorization. Even successful FIS auth and FCM registration do not prove Locket delivery. Backend ACK and real event delivery require a later, explicitly authorized test; they are intentionally not part of this diagnostic.
- Do not share unfiltered SDK logs, tokens or credentials. For another diagnostic attempt, close and restart the process; the probe runs at most once per process.
