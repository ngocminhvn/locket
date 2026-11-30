# Widget refresh: private FCM cron

Android subscribes to `widget-refresh` only with an active account and at least one widget, using private project `locket-4421d` (sender 796160198324). Diagnostic builds do not participate. Chat and original Locket auth remain independent.

Cloudflare Worker `locket-widget-cron` sends a normal-priority data-only topic tick, targeting an 8-minute cadence. Exact UTC cron pair: `0,8,16,24,32,40,48,56 0-22/2 * * *` and `4,12,20,28,36,44,52 1-23/2 * * *`. Use a dedicated FCM API Admin service account in the encrypted Worker secret `FCM_SERVICE_ACCOUNT`; never commit its JSON. Public and preview URLs are disabled. Keep the message type/topic `widget-refresh`, collapse key `widget-refresh` and preferably TTL 480s (900s remains compatible; collapse key limits stale pending ticks).

Android schedules a network-constrained one-shot job only when the screen is interactive, and checks again at execution. An off-screen FCM tick records a process-local pending signal without calling the API. A dynamic SCREEN_ON receiver exists only while a tick is pending. If the process is alive and at least 8 minutes have elapsed since the last successful widget refresh (or the previous automatic attempt during migration), screen-on requests a network-constrained one-shot catch-up without the cron jitter. If the process is reclaimed the pending signal disappears; the next eligible FCM tick refreshes. Success consumes the pending generation unless a newer tick arrived; failures keep it pending. Removing the last widget or logging out clears it. No repeating Android alarm, permanent receiver, service or high-priority notification. Automatic jobs coalesce with a 5-minute attempt guard and 0–60s random delay. Manual refresh bypasses the screen and automatic attempt checks. Android delivery and timing are not guaranteed under Doze, force-stop or OEM restrictions.

Each eligible tick checks latest moments per widget selection. If unchanged, badge history can reuse the prior count for up to 30 minutes, with normal daily full reconciliation. New latest moments, changed baseline and manual refresh still scan history. Delayed/backdated or deleted older posts may take until the next reconciliation to be reflected. Unchanged complete widget render signatures skip bitmap decoding and launcher updates; explicit UI/configuration renders and failed images are not skipped.

## Acceptance tests
- Screen on, valid subscribed widget, cron tick: FCM log and one job; no visible notification.
- Screen off: no automatic network refresh. With a pending FCM and live process, screen-on after the 8-minute success guard requests one catch-up; before the guard it does nothing. Failed or cancelled jobs retain pending state. Test process reclaimed (fallback to next FCM), logout, last widget removal, manual success, and battery restrictions.
- Manual tap remains available; no automatic spinner.
- Unchanged latest: badge cache reused briefly; identical complete widget render skipped.
- Changed moment, selection, badge baseline, frame or missing image: render as needed.
- No widget or active account: no automatic network; unsubscribe on last widget removal or logout.
- Verify Cloudflare log `Widget refresh FCM accepted`, then client logs `LocketPush` and `LocketWidget`. A server send is not a device receipt.
- Compare 24-hour battery and data usage on the same device; no guarantee of parity with official Locket.

References: https://firebase.google.com/docs/cloud-messaging/send/v1-api and https://developers.cloudflare.com/workers/configuration/cron-triggers/ .
