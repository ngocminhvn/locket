# SignatureKiller (ApkSignatureKillerEx port)

This directory vendors the `sigkiller.py` port of
[ApkSignatureKillerEx](https://github.com/L-JINBIN/ApkSignatureKillerEx) by
L-JINBIN, together with `apktool.jar` (Apache License 2.0) and the LSPosed
`hiddenapibypass` smali helper.

It injects `KillerApplication`, which replaces `PackageInfo.CREATOR` so
`PackageManager` reports the original Locket certificate. This is what lets the
`locket-4252a` Firebase project accept FIS/FCM requests from a locally signed
build. If an origin APK is supplied, it is embedded at
`assets/SignatureKiller/origin.apk` and the native hook redirects APK file reads
to it as well.

**Only use this on APKs you own or are authorized to test.**

`origin-cert.pem` is the public signing certificate of the official Locket
1.247.2 APK (SHA-1 `187A27D3D7364A044307F56E66230F973DCCD5B7`). It contains no
private key.

## Usage

CI passes the repository keystore explicitly:

```bash
python3 tools/sigkiller/sigkiller.py app-release.apk \
  --cert tools/sigkiller/origin-cert.pem \
  --package com.locket.Locket \
  --apktool tools/sigkiller/apktool.jar \
  --zipalign "$ANDROID_HOME/build-tools/36.0.0/zipalign" \
  --apksigner "$ANDROID_HOME/build-tools/36.0.0/apksigner" \
  --keystore "$KEYSTORE" --alias androiddebugkey \
  --ks-pass android --key-pass android \
  -o output/Locket-goldpush.apk
```

Pass `--origin <original.apk>` only if you have the original signed APK and want
the native hook to serve it. Without it, the target APK is embedded and only the
Java certificate is spoofed, which is enough for Firebase Installations.
