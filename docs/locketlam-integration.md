# LocketLam integration — API verification and incremental implementation

Scope selected by owner: read-receipt privacy, in-app moment sharing, adaptive video compression, decorative presets, API modularization, and API documentation/examples. Excludes WebSocket, push changes, identity spoofing, and unrelated loading/cache changes.

References (pinned):
- [Android baseline 927537ed](https://github.com/ngocminhvn/locket/tree/927537ed566301e12741169582e3b4bac460b417)
- [LocketLam chat](https://github.com/leanhminh2104/locketlam/blob/1cc48f80a3ad59e1ecbecacbd5358af6f03b55b5/locketlam/modules/chat.py)
- [LocketLam moments](https://github.com/leanhminh2104/locketlam/blob/1cc48f80a3ad59e1ecbecacbd5358af6f03b55b5/locketlam/modules/moments.py)
- [LocketLam presets](https://github.com/leanhminh2104/locketlam/blob/1cc48f80a3ad59e1ecbecacbd5358af6f03b55b5/locketlam/caption_presets.json)
- [Existing Android API specification](Locket-API-Spec-1.247.3.md)

**Evidence levels:** Android source/spec observed; Python source observed; live behavior unverified. An upstream implementation is not a server guarantee. Examples below are protocol illustrations for authorized test accounts, not fabricated production data. Never record bearer tokens, message text, private media URLs, or raw personal identifiers in test reports.

## P1: read receipts

Current code: LocketViewModel.sendsReadReceipts gates calls in startChatListener and fetchChatMessagesAndMarkRead; LocketApiClient.markConversationAsRead sends conversation_uid only. When receipt is disabled, server unread count may remain nonzero.

Existing Android payload:
```json
{"data":{"conversation_uid":"<authorized conversation id>"}}
```
Python candidate (NOT verified):
```json
{"data":{"conversation_uid":"<authorized conversation id>","send_read_receipt":false}}
```

Test on two consenting accounts A/B: B sends a message; A has receipt disabled. Confirm B's actual read timestamp/state remains unchanged while A's server unread count becomes zero, even after app restart. Check both foreground listener and REST refresh paths. Repeat with enabled setting and reconnection; check unknown-field rejection and account switching. A successful callable status alone cannot establish privacy. Do not send the candidate from a private-mode account before its behavior is proven on controlled test accounts. If server ignores the flag, preserve the current no-call behavior; consider a local read watermark as an explicitly local-only feature, not a server read state.

Implementation after verification: explicit privacy mode parameter at the API boundary; use a single mark-read coordinator for both callers, scoped by account/conversation and message watermark, with dedup, cancellation and unread update only after verified success. Never fall back to receipt-enabled requests when privacy mode is active.

## P1: in-app moment sharing

Current Android Rust payload requires nonblank msg and receiver_uid, sends explicit moment_uid:null for ordinary messages; the ViewModel already accepts a moment UID for replying and maintains client_token/retry logic. MomentActionsSheet currently exports a downloaded file to other apps. Python sends a zero-width space for a moment-only message and adds extra fields; this is a candidate, not an established Android contract.

Baseline ordinary message:
```json
{"data":{"msg":"<user-entered text>","receiver_uid":"<friend uid>","moment_uid":null,"client_token":"<stable request UUID>"}}
```
Candidate moment-only payload (first test the minimal Android contract):
```json
{"data":{"msg":"\u200b","receiver_uid":"<authorized friend uid>","moment_uid":"<canonical moment uid>","client_token":"<stable request UUID>"}}
```

Validate exact server response, canonical message ID, association of client token, rendering on stock Android/iOS, and whether a moment is a share or merely a reply. Test own shared moments, recipient-authorized friend moments, deleted moments, video, and private/self-only moments. Never broaden an audience or reupload someone else's private media. Restrict to own shareable moments initially unless server authorization of other cases is established. Do not use hidden whitespace tricks unless necessary and validated; preserve real message text and avoid rendering placeholder text in UI. Add "Gửi qua Locket" to the existing sheet, reuse real friend picker, explicit recipient confirmation, progress/error/retry, and do not download/upload media for a reference-only share. Keep external share unchanged. Retry same stable token only after checking whether prior send succeeded; never synthesize success.

## P1: adaptive video compression

Keep MomentVideoLimits.MAX_DURATION_MS=20000 and MAX_BYTES=100000000 (recording/import limit). Python's 6 MiB target is not proof of an Android upload limit. Measure supported uploads before changing hard limits. Existing playback uses Media3 1.11.1 and shared cache; leave playback/cache untouched.

For an accepted, playable file already within verified target, pass through. Otherwise calculate target total bit rate from target bytes, duration and measured container overhead, then subtract chosen audio bit rate. Respect source quality, aspect ratio, orientation, frame rate and duration; don't upscale. Start with device hardware AVC/H.264 encoder (Media3 Transformer version aligned with existing Media3), optionally use HEVC only when receiver/server compatibility has been proven. No FFmpeg binary or Python runtime in APK. Perform export in bounded cancellable work outside Compose, using durable upload-store input and temporary output; atomically publish validated output, retain original for saving/retry, don't overwrite source. Cancellation or failure must leave recoverable original. Validate resulting bytes, duration, rotation, audio and first/last frame before upload; if export is ineffective or output exceeds verified limit, report real error or use original only if accepted by server.

Tests: small original bypass; high-bitrate 20s video; variable frame rate; portrait/landscape; silent/no audio; corrupt input; cancel/restart; insufficient disk; no hardware HEVC support; recipient playback; compare upload bytes, elapsed encode/upload time, battery and heat on Realme C55 and other devices. No performance claim before measurements.

## P2: decorative captions

Six selected static_content presets added in commit [83be6a9](https://github.com/ngocminhvn/locket/commit/83be6a9393cfd61b45522c8d1ab7d75546e5a029). Existing presets were not duplicated. Source MIT copyright and permission notice are preserved in SendMomentScreen.kt. Do not import unsupported types, arbitrary seasonal dates, or custom IDs wholesale; the upstream catalog contains 158 total entries including non-decorative entries. Test one-overlay constraint, payload/preview parity, widget rendering, scroll, text contrast and server acceptance. Keep five visible pager indicators. Move catalog to dedicated model after compilation and device testing; do not alter dynamic review/music/weather/location captions.

## P2: API modularization

LocketApiClient.kt baseline is 2711 lines. Refactor by extracting pure payload/response helpers first, then domain implementations behind the existing facade, without changing caller signatures, endpoint contracts, request count, timeouts, transport reuse, refresh mutex, account checks, cancellation semantics or error handling.

- AuthApi: token management, login and account context.
- ChatApi: conversation fetch/Listen, paginated messages, read, send, reaction, delete.
- MomentsApi: feed/history, moment actions, uploads.
- SocialApi: friends, invites, groups, block/unblock.
- ProfileApi: account/profile/avatar.
- Shared transport: one owner of authenticated callable envelope, token refresh, OkHttp and parsing; no cycles or separate independent token caches.
- Rust retains pure parsing/policy; Kotlin owns Android I/O, Room, UI and media.

Migrate and test one domain per commit; start with chat payload helpers and read coordinator after verification. No broad automated visibility change, new network clients, giant file split, or repository migration merely to reduce line count. Compare endpoint payloads, nullable fields, response parsing and request counts before/after.

## P2: API examples and acceptance

For every new endpoint or field document HTTP method, path, auth requirements (no keys/tokens), sanitized envelope, verified response fields, status/error handling, retries/idempotency, privacy and evidence (app version and capture date). Distinguish unknown from empty. The existing callable contract unwraps result before reading status, errors and data. Do not use status 200 alone to infer unrelated semantic guarantees. Store no session dumps in git.

Example test sequence (manual, own consenting accounts): authenticate -> load conversation -> send normal message -> confirm with Firestore -> test candidate share in controlled conversation -> verify dedup and rendering -> test disabled read receipt on both accounts -> confirm local and server unread status. Never run destructive calls automatically.

Before declaring implementation complete: cargo test --manifest-path rust-core/Cargo.toml --locked; Kotlin compilation and Android unit tests with supported JDK/SDK; signed release device test when owner explicitly requests build. CI is manual-only per AGENT.md. This review environment has no Android SDK or Cargo and cannot resolve GitHub via git; connector source access is available. No live account tests were performed. All candidate behaviors remain unverified; this document is an implementation/validation guide, not proof that the remaining features have shipped.

## Incremental source changes

- Extracted five existing chat mutation methods into `api/ChatActionsApi.kt` (mark read, add/remove reaction, delete and report). The public facade signatures, JSON fields, response checks, dispatchers and deletion policies remain unchanged; the module uses the facade's existing transport rather than creating a new client. Send, Firestore Listen and message pagination remain in the facade for later tested extraction.
- Moved the existing six decorative presets and their MIT attribution into `ui/screens/DecorativeCaptionCatalog.kt` without changing the catalog, selection, payload or rendering.
- Adaptive video upload is already implemented as an opt-in experiment in commit 70564ba; see [experimental-video-upload.md](experimental-video-upload.md). No hard upload-limit claim or automatic activation.
- Read-receipt privacy and moment-only sharing remain gated on live two-account verification as above. No candidate requests have been enabled or sent. Kotlin compilation and device tests remain pending.
