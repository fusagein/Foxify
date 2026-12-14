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

Foxify itself is licensed under the GNU General Public License v3.0 or later (see the
repository `LICENSE`). sing-box (`libbox`) is GPL-3.0; the AAR carries its own licence and
is redistributed unmodified by the build. Foxify is an independent client and is not
affiliated with Mozilla.


## Two cores, one app

The Windows client bundles a sing-box build whose `http` outbound speaks **HTTP/2** to
Mozilla's MASQUE edges and rotates the bearer token itself (`version`,
`disable_version_fallback`, `dynamic_bearer_token`). That build is not published as an
Android library.

The published JitPack artefact stops at **1.14.2**, whose `http` outbound is **HTTP/1.1
CONNECT only**. An HTTP/2-only edge answers such a CONNECT with `400`, so the tunnel comes
up, the interface exists, and not a byte passes. This is exactly the
"connected but nothing works" state the Android client was reported in.

So two APKs are built from two flavours:

| flavour | core | outbound shape |
|---|---|---|
| `foxifyCore` | bound by CI from the `core-v1` source archive | HTTP/2 + rotating bearer |
| `play` | published libbox 1.14.2 | HTTP/1.1 CONNECT |

The app does not guess: `CoreCapabilities` hands the core two tiny documents and keeps the
one it accepts, and `CoreConfig` emits that shape. Diagnostics shows both the version and
the accepted shape, and Home shows them under the dial.

### CI

`.github/workflows/android.yml` runs on the dedicated `sengi.run` runner because the bind
needs the NDK and about twenty minutes of CPU:

1. `android/build-libbox.go` runs `gomobile bind` over the source archive;
2. `scripts/probe-core-config.py` proves which shapes each AAR's core accepts;
3. Gradle builds six APKs (2 cores x 3 ABIs) and the release publishes all of them.

### One known difference between the two libbox APIs

The Foxify core's `PlatformInterface` has two extra methods — `usePlatformAutoRedirect`
and `createAutoRedirect` — that 1.14.2 does not. They are deliberately **not** overridden
in `Platform.kt`: declaring an undefined method breaks the 1.14.2 compile, and the core's
own default answers "not supported", which is the truth for a `VpnService` tunnel that
owns routing itself. If a future core makes them abstract, `Platform.kt` needs both and
the `play` flavour has to be dropped.


## Updating the app instead of reinstalling it

Android refuses to install an APK over an existing one unless the signature matches and
the `versionCode` is not lower. Two things make that true here:

* `versionCode` comes from the workflow run number (`-PversionCode=...`), so every
  published build is an upgrade;
* the APK is signed with one key that does not change between builds.

Add these repository secrets once (Settings -> Secrets and variables -> Actions):

| secret | value |
|---|---|
| `FOXIFY_KEYSTORE` | the `.jks` file, base64 encoded: `base64 -w0 foxify.jks` |
| `FOXIFY_KEYSTORE_PASSWORD` | the store password |
| `FOXIFY_KEY_ALIAS` | the key alias |
| `FOXIFY_KEY_PASSWORD` | the key password |

Generate the key once, anywhere, and keep it:

```bash
keytool -genkeypair -v -keystore foxify.jks -alias foxify \
        -keyalg RSA -keysize 4096 -validity 10000 \
        -storepass "$(openssl rand -hex 16)" \
        -keypass  "$(openssl rand -hex 16)"
```

Version 4.1.0 was published with a per-run debug key, so the first build signed with this
key is a **one-time uninstall**. Every build after that installs over the previous one.

Without the secrets the workflow still builds, and warns in the log that the APK is not an
update.

## Which machine builds it

`runs-on` reads the repository variable `SENGI_RUNNER_LABELS`; unset, it is
`ubuntu-latest`. To use the dedicated runner, set the variable to a JSON array of labels
it actually carries, e.g. `["self-hosted","linux","x64"]`. A job that waits forever for a
label no runner has is the failure mode this avoids — `runs-on` matches labels, never a
runner's name.
