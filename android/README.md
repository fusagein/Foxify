# Foxify for Android

A native Android client for Firefox VPN: Kotlin, Jetpack Compose, and the sing-box core.
No WebView, no browser engine, no remote UI — every screen is drawn by Compose and every
byte of tunnel traffic goes through `libbox.so` in this process.

## Install

Open **Actions → Android APK** on the latest green run, or the **Releases** page, and
install `Foxify-4.1.0-arm64-v8a.apk` on the phone. That is the build for every phone made
in the last eight years; `armeabi-v7a` is for old 32-bit devices and `x86_64` for
emulators.

The APK is signed with a key generated inside CI, so Android shows the usual
"sideloaded app" warning the first time. Nothing on your side needs to be built.

## What works

- **Sign-in** against a real Firefox Account: PBKDF2 `quickStretch`, Hawk request signing,
  email-code and TOTP two-step verification, refresh-token rotation, session destroy on
  sign-out.
- **A real tunnel**: the app asks Guardian for a proxy pass, builds a sing-box document
  with an HTTP/2 CONNECT outbound to the nearest Mozilla edge, and hands the VpnService
  file descriptor to the core. Throughput and totals on screen are the core's own
  counters.
- **Locations** from Mozilla's live server directory, with a measured TCP round trip per
  country; picking one while connected reconnects through the new edge.
- **Split tunnelling**: apps you exclude are excluded by `VpnService.Builder`, not by a
  stored preference that does nothing.
- **Activity** records daily totals locally so today / week / month / 14-day chart survive
  restarts.

## Layout

```
app/src/main/java/io/foxify/android/
  MainActivity.kt          the only Activity: engine init, notification permission, Compose host
  engine/                  sing-box integration (service, platform bridge, config, controller)
  data/                    persistence, server directory, usage meter, formatting
  net/                     Firefox Accounts (FxA) and Mozilla Guardian clients
  ui/                      Compose screens, theme, hand-drawn icon set
```

## Building it yourself

The core is a 118 MB prebuilt AAR and is **not** in git. CI fetches it; to build locally:

```bash
cd android
mkdir -p app/libs
curl -L -o app/libs/libbox.aar \
  https://jitpack.io/com/github/singbox-android/libbox/1.14.2/libbox-1.14.2.aar
gradle :app:assembleRelease    # needs JDK 17 and Android SDK 35
```

`local.properties` must point `sdk.dir` at your SDK. The wrapper is intentionally absent —
CI provides Gradle 8.13.

## Licensing

sing-box (`libbox`) is GPL-3.0; the AAR carries its own licence and is redistributed
unmodified by the build. Foxify is an independent client and is not affiliated with
Mozilla.
