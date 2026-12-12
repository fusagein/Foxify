# Changelog

All notable changes to Foxify. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and the project uses [semantic versioning](https://semver.org/).

## [4.0.0] — 2026-12-12

The rebuild. Everything the user sees is new; the network engine is the same code that powered
the previous builds, moved into its own project and re-tested.

### Added

- **New shell** — an Avalonia 12 window with a custom title bar, tray icon, single-instance
  activation and a WebView2-hosted interface served from memory over loopback.
- **New interface** — near-black surfaces with a single dark-orange accent, Inter type, original
  Tabler outline icons, and a motion system built on transform/opacity transitions only.
- **Connection screen** — state-aware power control (idle → connecting → connected / attention),
  square download/upload boxes, live throughput sparkline, safety summary.
- **Locations** — searchable country/city list from Mozilla's live directory, favourites,
  TCP latency probing, per-row ping badges.
- **Activity** — today / week / month / all-time payload from the local core, a 14-day chart,
  and the raw core log with copy-to-clipboard.
- **Settings** — grouped, collapsible sections for tunnel mode, DNS, IP family, MTU, LAN bypass,
  startup behaviour and the user agent.
- **`Foxify.Engine`** project (`net10.0`) with the accounts, Guardian, directory, core supervisor,
  usage tracker and settings store — buildable and testable without a UI.
- **CI** — Windows runner runs the engine tests, publishes the single-file executable and renders
  interface snapshots; tag pushes attach `Foxify.exe` + SHA-256 to a GitHub release.

### Changed

- The interface is embedded as resources and served over a tokenised loopback listener, so the
  distribution stays one file and no HTML is written to disk.
- The sing-box core and wintun driver are fetched from the `core` release by
  `scripts/fetch-core.(ps1|sh)` instead of being committed, keeping clones small.
- Data directory renamed from `%APPDATA%\Foxify-Beta` to `%APPDATA%\Foxify`.
- Secrets (session token, local proxy password) remain DPAPI-protected for the current user.

### Removed

- Light theme, the experimental dock/nav experiments, and the unused dashboard artwork.
- `Avalonia.Diagnostics`, which has no 12.x package and broke clean restores.

### Known limitations

- No kill switch. Traffic outside the proxy is not captured.
- TUN, DNS and leak behaviour have not been independently audited on real hardware.
- UDP 443 is not tunnelled; QUIC blocking is a troubleshooting switch only.
