# RossRadio

Podcasts and live radio for Android, with Android Auto support.

## Get the APK

Every push to `main` builds an APK with GitHub Actions:
**Actions → latest "Build APK" run → Artifacts → RossRadio-apk** (a zip holding the APK).
Tagged versions (`v1.0`, …) are also attached to **Releases**.

On the phone, allow installing apps from your browser or file manager, then open the APK.
New builds install over the old one and keep your data.

## Android Auto (sideloaded app)

1. Open the Android Auto settings on the phone.
2. Tap **Version** 10 times to unlock developer settings.
3. In the ⋮ menu → **Developer settings**, turn on **Unknown sources**.

## Signing key

`keystore/rossradio.jks` is committed on purpose so every CI build has the same signature.
It is fine for a personal, sideloaded app; use a private key if the app ever goes to the Play Store.
