# Experimental video upload

Opt-in under Mod Center > Tối ưu tải video (thử nghiệm). Default off. Uses existing Locket Storage credentials, never the personal Firebase configuration. Images, capture limits (20 s/100 MB), and postMomentV2 remain unchanged.

- Preserve original file in private upload queue; attempt Media3 hardware H.264/AAC export only for larger clips, with a ~6 MiB target (not a server limit), bounded export and original fallback.
- Select output before network requests and retain selection on retry. Session URL is persisted privately; query server offset before retry; chunks are at most 1 MiB. Verify returned object metadata and final status before publishing. No automatic replay of postMomentV2.
- Protocol sources: [Firebase Android SDK](https://github.com/firebase/firebase-android-sdk/tree/main/firebase-storage/src/main/java/com/google/firebase/storage/network), [historical iOS HAR](https://github.com/Aedotris/firebase-locket-img/tree/main/LoggedReq). Actual Locket bucket support for Android POST chunk/query is not yet verified; historical iOS used PUT for finalize. No live test or Android build performed in connector-only environment.
- Test on authorized accounts: upload small and large videos; force disconnect mid-chunk, kill/restart, retry; verify offset query, final metadata and receiver playback. Test software-only device, HDR/orientation, cancel, account switch, server error, expired session and ambiguous final response. Do not log session URLs or tokens.
- If experimental upload fails, do not discard a job with a possibly completed upload before checking its status. Existing session retries remain resumable even when switch is off. New jobs with switch off use existing media upload.
