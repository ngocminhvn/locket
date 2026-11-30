# Widget refresh: private FCM cron

The Android app subscribes to `widget-refresh` only when logged in with at least one widget, and only on our private Firebase project `locket-4421d` (sender 796160198324). The original Locket notification-token API is not used for this private-project registration. Diagnostic builds and builds without Firebase config do not participate.

Google Cloud Scheduler sends a data-only topic message every 15 minutes. No Cloudflare, Cloud Functions, service-account key download, periodic Android job, or visible notification is required. The existing one-shot WidgetRefreshJob fetches data using the logged-in account on the phone. Automatic jobs are coalesced, have up to 60 seconds random delay and a 10-minute per-account attempt guard. Manual refresh remains available. Multiple widget selections and badge history may still require multiple original API calls; no claim is made about Locket's rate limit.

## Configure Google Cloud Console

Project: `locket-4421d`. Billing is required for Cloud Scheduler; verify the billing account's free jobs allowance before activating. Enable Cloud Scheduler API and Firebase Cloud Messaging API. Create a dedicated service account (e.g. widget-cron) and grant only the Firebase Cloud Messaging API Admin role on this project. Do not create or export a JSON key.

Create one HTTP Cloud Scheduler job:

- Name: widget-refresh
- Frequency: `*/15 * * * *`
- Time zone: Etc/UTC
- URL: `https://fcm.googleapis.com/v1/projects/locket-4421d/messages:send`
- Method: POST
- Header: Content-Type: application/json
- Authentication: OAuth token (not OIDC), dedicated service account, scope `https://www.googleapis.com/auth/firebase.messaging`
- Retry attempts: 0 (next tick replaces failed ticks)
- Body:

```json
{"message":{"topic":"widget-refresh","data":{"type":"widget-refresh","v":"1"},"android":{"priority":"NORMAL","collapse_key":"widget-refresh","ttl":"900s"}}}
```

The user configuring the job needs permission to act as the service account, and the Cloud Scheduler service agent needs its standard service-agent role. Use Force run once after installing the app, logging in and adding a widget. Check the Scheduler execution log for a successful FCM API response, then check client logs (tags LocketPush and LocketWidget). A successful send is not a receipt confirmation.

## Acceptance tests

- A subscribed app receives a data-only tick and schedules one job; no system notification.
- App removed from recents or process reclaimed: test real device. Doze and OEM restrictions may delay delivery; force-stop prevents delivery until reopened.
- No widget or no active account: no automatic network refresh; removing the final widget or logging out requests unsubscribe.
- Multiple rapid ticks: no stacked refresh jobs; multiple widgets reuse existing per-selection fetch dedup.
- Unconfigured/diagnostic builds compile and do not subscribe.
- Pause the Scheduler job to disable remote ticks. Manual refresh still works.

References: https://firebase.google.com/docs/cloud-messaging/send/v1-api and https://docs.cloud.google.com/scheduler/docs/http-target-auth .
