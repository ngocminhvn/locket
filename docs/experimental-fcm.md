# Experimental FCM (Release and Dev)

This experiment keeps com.locket.app and the existing 15-minute non-wakeup RTC alarm.
It does not add a persistent connection, foreground service, or new polling loop.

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
Expect "FCM token obtained", then "Server acknowledged token; delivery not yet verified" if the callable explicitly acknowledges the request. A successful token request is not proof of server delivery.
Send a Firebase Console test data message using authorized sender credentials to verify the client transport first. Then have a friend post a real moment without opening this app. Look for "FCM received; enqueue widget refresh" and verify the widget, including while the process is backgrounded. The app does not log tokens or message contents.

## Unknowns / limitations
- setNotificationToken fields are statically documented, not live verified; the exact success envelope and installation_id format remain unverified. This experiment uses a stable random installation UUID, not a copied original installation ID.
- Firebase sender authorization is required for delivery; a separate project may not receive pushes from Locket. A 2xx registration is insufficient evidence. Notification-only messages may be handled by Android/FCM without entering onMessageReceived.
- Token deletion on logout is best effort; server-side unregister payload is not yet verified. Do not rely on logout alone to remove backend registrations; test with a dedicated account.
- Push is only a widget invalidation signal; existing authenticated network fetch determines content. No new chat or friend notification rendering yet. JobScheduler may still delay refresh.
- Token renewal is handled when callbacks are delivered or the app is opened; no guaranteed periodic refresh of token registration.
