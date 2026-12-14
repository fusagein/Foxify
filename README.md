<div align="center">

**🇺🇸 English** &nbsp;/&nbsp; [🇮🇷 فارسی](#-فارسی)

</div>
<br>

<p align="center"><img src="docs/brand/foxify-mark.webp" width="128" alt="Foxify"></p>

<h1 align="center">Foxify</h1>

<p align="center"><b>Unofficial project.</b> Foxify is an independent client for the Firefox VPN network. It is not made, owned, sponsored, or endorsed by Mozilla, and is not affiliated with Mozilla in any way. See the <a href="#disclaimer">disclaimer</a>.</p>

<div align="center">

[![Downloads](https://img.shields.io/github/downloads/fusagein/Foxify/total?style=flat-square&logo=github&label=Downloads)](https://github.com/fusagein/Foxify/releases)
[![Android](https://img.shields.io/github/v/release/fusagein/Foxify?style=flat-square&label=Android&filter=android-*&logo=android&logoColor=white)](https://github.com/fusagein/Foxify/releases)
[![Windows](https://img.shields.io/github/v/release/fusagein/Foxify?style=flat-square&label=Windows&filter=v*&logo=windows&logoColor=white)](https://github.com/fusagein/Foxify/releases)
[![License](https://img.shields.io/badge/license-GPL--3.0-1f1a16?style=flat-square)](LICENSE)
[![build](https://github.com/fusagein/Foxify/actions/workflows/build.yml/badge.svg?style=flat-square)](https://github.com/fusagein/Foxify/actions/workflows/build.yml)
[![Android APK](https://github.com/fusagein/Foxify/actions/workflows/android.yml/badge.svg?style=flat-square)](https://github.com/fusagein/Foxify/actions/workflows/android.yml)

</div>

## What is Foxify?

**Foxify** is free, open-source (GPL-3.0) client for the Firefox VPN network. You sign in with your own
Firefox Account, and your traffic rides Mozilla's servers on **Fastly**'s infrastructure over
secure **HTTP/2** tunnels, through a bundled **sing-box** core.

For **Windows and Android** — no WebView, no browser engine, no telemetry — and built to keep
working on networks that block the obvious paths.

<p align="center"><a href="docs/screenshots/hero.png" target="_blank"><img src="docs/screenshots/hero.png" width="860" alt="Foxify for Windows and Android"></a></p>

## 🚀 Main features

🪟 **Windows 10/11** — native Avalonia interface, one self-contained `Foxify.exe`, no installer, no .NET runtime to install

📱 **Android 8+** — Kotlin and Jetpack Compose, a real `VpnService` tunnel with the core in-process, arm64 and x86_64

🦊 **A real Firefox Account** — PBKDF2 `quickStretch`, Hawk request signing, email-code and TOTP two-step verification, rotating refresh tokens

🌐 **Mozilla's live directory** — searchable countries with a measured TCP round trip per location, favourites, and the best edge picked for you

⚡ **Fast, stable connections** — HTTP/2 CONNECT to Mozilla's MASQUE edges with a rotating bearer token; both cores are bundled because which one an edge accepts is measured, not assumed

🧱 **Built for restricted networks** — TLS ClientHello fragmentation, record fragmentation, IPv4-only DNS, QUIC blocking, an optional **SOCKS5/HTTP upstream proxy for the control plane only**, and an automatic retry when the token endpoint is region-blocked (HTTP 451)

🛡 **Kill switch** *(Windows)* — real Windows Firewall rules that block everything except the local proxy, DHCP and (optionally) the LAN while the tunnel is up, cleaned up on disconnect, exit and repair

🔄 **Auto-reconnect** — re-dials with exponential backoff when the core dies or the network changes, and stays quiet when you disconnected on purpose

🔀 **Smart routing** — split tunnelling on Android (apps excluded by `VpnService.Builder`, not by a setting that does nothing)

💾 **Activity you can trust** — today / week / month / all-time payload counted by the core itself, a 14-day chart, and the raw core log when you need it

🔒 **Encrypted DNS** — DNS over HTTPS through the tunnel by default; Cloudflare, Quad9, custom, or the platform resolver, on your terms

🌙 **Dark only** — near-black surfaces, one dark-orange accent, everything drawn by the app itself

🩺 **Diagnostics that tell the truth** — the exit address probed both directly and through the tunnel, core logs, and a plain answer when the tunnel is up but nothing passes

## 📸 Screenshots

**Windows**

<table>
<tr>
<td width="50%"><img src="docs/screenshots/01-connection.png" alt="Connection"></td>
<td width="50%"><img src="docs/screenshots/02-locations.png" alt="Locations"></td>
</tr>
<tr>
<td width="50%"><img src="docs/screenshots/03-activity.png" alt="Activity"></td>
<td width="50%"><img src="docs/screenshots/04-settings.png" alt="Settings"></td>
</tr>
<tr>
<td width="50%"><img src="docs/screenshots/05-account.png" alt="Account"></td>
<td width="50%"><img src="docs/screenshots/06-connecting.png" alt="Connecting"></td>
</tr>
</table>

Every Windows screenshot is rendered from the shipping XAML by `tools/Foxify.Showcase` in CI —
if a screen fails to build or render, the build fails.

**Android**

<p align="center">
<img src="docs/screenshots/android/01-home.webp" width="200" alt="Protected">&nbsp;&nbsp;
<img src="docs/screenshots/android/02-home-idle.webp" width="200" alt="Not protected">&nbsp;&nbsp;
<img src="docs/screenshots/android/03-account.webp" width="200" alt="Firefox Account">&nbsp;&nbsp;
<img src="docs/screenshots/android/04-activity.webp" width="200" alt="Activity">
</p>

## 📥 Download

<table>
<thead>
<tr><th>System</th><th>Download</th></tr>
</thead>
<tbody>
<tr>
<td>Android<br><sub>foxifyCore · HTTP/2 + rotating token</sub></td>
<td>
<a href="https://github.com/fusagein/Foxify/releases/download/android-v4.1.0-48/Foxify-4.1.0-foxifyCore-arm64-v8a.apk"><img src="https://img.shields.io/badge/APK-ARMv8-1a7f37?logo=android&logoColor=white" alt="APK ARMv8"></a><br>
<a href="https://github.com/fusagein/Foxify/releases/download/android-v4.1.0-48/Foxify-4.1.0-foxifyCore-x86_64.apk"><img src="https://img.shields.io/badge/APK-x64-2da44e?logo=android&logoColor=white" alt="APK x64"></a>
</td>
</tr>
<tr>
<td>Android<br><sub>play · libbox 1.14.2, HTTP/1.1 CONNECT</sub></td>
<td>
<a href="https://github.com/fusagein/Foxify/releases/download/android-v4.1.0-48/Foxify-4.1.0-play-arm64-v8a.apk"><img src="https://img.shields.io/badge/APK-ARMv8-1a7f37?logo=android&logoColor=white" alt="APK ARMv8"></a><br>
<a href="https://github.com/fusagein/Foxify/releases/download/android-v4.1.0-48/Foxify-4.1.0-play-x86_64.apk"><img src="https://img.shields.io/badge/APK-x64-2da44e?logo=android&logoColor=white" alt="APK x64"></a>
</td>
</tr>
<tr>
<td>Windows<br><sub>10/11 x64 · one file, no installer</sub></td>
<td><a href="https://github.com/fusagein/Foxify/releases/download/v4.3.0/Foxify.exe"><img src="https://img.shields.io/badge/Foxify.exe-x64-0550ae?logo=windows&logoColor=white" alt="Foxify.exe x64"></a><br><a href="https://github.com/fusagein/Foxify/releases/download/v4.3.0/Foxify.exe.sha256"><img src="https://img.shields.io/badge/SHA256-verify-0969da" alt="SHA256"></a></td>
</tr>
</tbody>
</table>

**Which file should I download?**

- **Android:** the APKs live on the [Releases](https://github.com/fusagein/Foxify/releases) page.
  **`foxifyCore`** is the core the Windows client bundles (HTTP/2 to the edge with a rotating
  bearer token) — **start here**. **`play`** is the published libbox 1.14.2 (HTTP/1.1 CONNECT
  only). **ARMv8** is for every phone from the last eight years; **x64** is for emulators.
- **Windows:** download `Foxify.exe`, compare it with `Foxify.exe.sha256`, and run it.
  Nothing else is required: Windows 10/11 x64 only, no WebView2, no installer, no runtime.
- **Which Android APK name is which:** `Foxify-<version>-foxifyCore-<abi>.apk` and
  `Foxify-<version>-play-<abi>.apk`. Signed with one key that never changes, so a new build
  installs **over** the previous one. The buttons above point at the newest published build;
  every earlier one stays on the [Releases](https://github.com/fusagein/Foxify/releases) page.

## 💻 Build from source

Requirements: **.NET 10 SDK** for the desktop app; **JDK 17 and Android SDK 35** for Android.
Everything heavy happens in GitHub Actions — the sing-box core is fetched or bound there, the
app is compiled, signed and published there.

```powershell
git clone https://github.com/fusagein/Foxify
cd Foxify

# 1. pull the bundled VPN core from the "core-v1" release (not stored in git)
./scripts/fetch-core.ps1

# 2. engine tests
dotnet run --project tests/Foxify.Tests/Foxify.Tests.csproj -c Release

# 3. one self-contained executable
dotnet publish src/Foxify.App/Foxify.App.csproj -c Release -r win-x64 `
  --self-contained true -p:PublishSingleFile=true `
  -p:EnableCompressionInSingleFile=true -o artifacts/win-x64
```

Android: open **Actions → Android APK** on the latest green run, or follow
[android/README.md](android/README.md). The core is a prebuilt AAR and is not in git.

### Repository layout

```
src/Foxify.Engine/     networking engine: accounts, Guardian, directory, kill switch, sing-box supervisor
src/Foxify.UI/         the interface: XAML views, theme tokens, custom controls, view-model (net10.0)
src/Foxify.App/        Windows shell: window chrome, tray, single instance, bundled core
android/               Android client: Kotlin, Jetpack Compose, libbox, VpnService
tools/Foxify.Showcase/ headless renderer used by CI to produce docs/screenshots (no display needed)
tests/Foxify.Tests/    engine test runner
scripts/               fetch-core, publish, build-libbox
docs/screenshots/      the images in this README, regenerated by CI
```

## 🧱 On restricted networks

Some networks — Iran is the example the client is tested against — block the paths this kind of
VPN normally uses. Foxify treats that as a design constraint, not an edge case:

- **The token endpoint can be region-blocked.** `vpn.mozilla.org` answers Iranian addresses with
  **HTTP 451 `unavailable_in_region`** while Mozilla's Fastly MASQUE edges stay directly
  reachable. Foxify retries the request on the doubled-slash path (the edge rule bypass
  upstream uses), says plainly when the block is the cause, and can send **only the control
  plane** through an upstream proxy — never your traffic.
- **TLS handshakes can be interrupted.** *Fragment TLS handshake* and *Fragment TLS records*
  split the ClientHello, which is what gets past middleboxes that drop a complete one.
- **DNS can be hijacked.** Android's `type: local` DNS is answered by the platform resolver on
  the physical network (`DnsResolver.rawQuery`, API 29+), never through the tunnel it is trying
  to bootstrap. When IPv6 is off, the DNS strategy is `ipv4_only`.
- **QUIC can be blocked.** *Block QUIC* makes sure the browser falls back to TCP instead of
  hanging on UDP 443.
- **A proxy can be the only way out.** Under **Settings → Restricted networks**, put your
  `http://` or `socks5://host:port` in the upstream field; it is validated before it is saved
  and used only for sign-in, the server directory and the token request.

## ⚠️ Limitations

- **Mozilla's servers only carry some ports.** TCP 80, 443, 8080, 8443; UDP 80, 443, 3478,
  8080, 8443 and 49152–65534. Mail ports and SSH (other than git over 443) are refused.
- **The kill switch needs administrator rights** *(Windows)*. Without elevation Foxify says so in
  Settings rather than pretending it is armed.
- **System proxy is not universal.** Apps that ignore the Windows proxy setting bypass the
  tunnel; the kill switch is the mitigation for that.
- **TUN and DNS behaviour** are configured conservatively but have not been verified against a
  leak-testing methodology on real hardware.
- **No kill switch on Android.** A Firefox Account with an active VPN plan is required.

## 🔒 Privacy

- Communication is only with `accounts.firefox.com` (sign-in), `vpn.mozilla.org` (proxy passes,
  entitlement), `firefox.settings.services.mozilla.com` (server directory), the configured DoH
  resolver, the edges Mozilla assigns, and the exit-IP check services used by *Check exit IP*.
- No telemetry, no analytics, no crash reporting.
- Windows local data lives in `%APPDATA%\Foxify`: `settings.json`, DPAPI-protected token files
  and `usage.json`. Account tokens and the local proxy password stay on your device.

## Changelog

See [CHANGELOG.md](CHANGELOG.md) for what changed in each release.

## Credits

- [Avalonia](https://avaloniaui.net/) — native desktop UI toolkit (views, controls, rendering)
- [sing-box](https://sing-box.sagernet.org/) — tunnel core (GPL-3.0, bundled as a separate process)
- [Jetpack Compose](https://developer.android.com/jetpack/compose) — Android interface
- [Tabler Icons](https://tabler.io/icons) — outline icon geometry (MIT)
- [Inter](https://rsms.me/inter/) — typeface (SIL OFL 1.1)
- [Wintun](https://www.wintun.net/) — TUN driver (see its licence)

Our sincere thanks to **Mozilla** and **Fastly**, whose network this project stands on. Neither
is involved in this project; see the disclaimer.

## Disclaimer

This app is an independent, unofficial client, made and maintained by its own developer. It is
not a Mozilla product: Mozilla did not make it, does not own, sponsor, or endorse it, and has
no part in its development or support. Questions and problems about the app belong in this
repository, not with Mozilla. "Firefox" and "Mozilla" are trademarks of the Mozilla Foundation.

You sign in with your own Mozilla account. The account's terms, data limit, and availability
are set by Mozilla. Your password and sign-in tokens stay on your device.

## Licence

GPL-3.0-or-later — see [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md). Third-party notices live in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

---

## 🇮🇷 فارسی

<p align="center"><img src="docs/brand/foxify-mark.webp" width="72" alt="Foxify"></p>

**فاکسیفای** یک کلاینت رایگان و متن‌باز برای شبکهٔ VPN فایرفاکس است؛ برای **ویندوز** و
**اندروید**، بدون WebView، بدون موتور مرورگر و بدون هیچ تلمتری. با حساب فایرفاکس خودتان وارد
می‌شوید و ترافیک شما از سرورهای موزیلا روی زیرساخت **Fastly** و روی تونل‌های امن **HTTP/2**
عبور می‌کند.

> این پروژه مستقل و غیررسمی است. توسط موزیلا ساخته، تأیید یا پشتیبانی نمی‌شود.

**ویژگی‌ها**

- 🪟 **ویندوز ۱۰/۱۱:** رابط بومی Avalonia، یک فایل `Foxify.exe` خودکفا؛ بدون نصب‌کننده و بدون نیاز به نصب .NET
- 📱 **اندروید ۸ به بالا:** Kotlin و Jetpack Compose، تونل واقعی `VpnService` با هستهٔ درون‌پردازه‌ای
- 🦊 **ورود واقعی با حساب فایرفاکس:** امضای درخواست Hawk، تأیید دو مرحله‌ای با کد ایمیل یا TOTP، توکن‌های چرخشی
- 🌐 **فهرست زندهٔ موزیلا:** انتخاب کشور با پینگ واقعی TCP، علاقه‌مندی‌ها و انتخاب خودکار بهترین لبه
- ⚡ **اتصال سریع و پایدار:** HTTP/2 CONNECT به لبه‌های MASQUE موزیلا؛ هر دو هسته همراه برنامه‌اند
- 🧱 **ساخته‌شده برای شبکه‌های محدود:** تکه‌تکه‌کردن ClientHello و رکوردهای TLS، DNS فقط IPv4، بستن QUIC،
  **پروکسی بالادست SOCKS5/HTTP فقط برای کنترل‌پلین**، و تلاش دوبارهٔ خودکار وقتی نقطهٔ توکن با خطای ۴۵۱ مسدود شده باشد
- 🛡 **کیل‌سوئیچ (ویندوز):** قوانین واقعی فایروال ویندوز؛ همه‌چیز جز پروکسی محلی، DHCP و (اختیاری) شبکهٔ محلی بسته می‌شود
- 🔄 **اتصال دوبارهٔ خودکار:** با backoff نمایی وقتی هسته از کار بیفتد یا شبکه عوض شود
- 🔀 **مسیریابی هوشمند:** split tunneling در اندروید
- 🔒 **DNS رمزنگاری‌شده:** DNS over HTTPS از داخل تونل به‌صورت پیش‌فرض (Cloudflare، Quad9، سفارشی یا resolver سیستم)
- 🩺 **عیب‌یابی صادق:** آدرس خروج هم مستقیم و هم از داخل تونل سنجیده می‌شود، لاگ هسته در دسترس است و اگر تونل بالا باشد ولی چیزی عبور نکند، صریح می‌گوید

**دریافت**

- **اندروید:** از صفحهٔ [Releases](https://github.com/fusagein/Foxify/releases). اول
  `foxifyCore-arm64-v8a` را امتحان کنید؛ `play` هستهٔ libbox 1.14.2 است و `x86_64` برای امولاتور.
  APKها با یک کلید ثابت امضا می‌شوند، پس نسخهٔ جدید روی نسخهٔ قبلی نصب می‌شود.
- **ویندوز:** `Foxify.exe` را دانلود کنید، با `Foxify.exe.sha256` بسنجید و اجرا کنید. فقط ویندوز ۱۰/۱۱ ۶۴بیتی لازم است.

**اگر اینترنتتان محدود است (مثلاً ایران)**

1. `vpn.mozilla.org` برای آدرس‌های ایران **HTTP 451** برمی‌گرداند، در حالی که لبه‌های Fastly مستقیماً در دسترس‌اند.
   فاکسیفای خودش مسیر جایگزین (اسلش اضافه) را امتحان می‌کند و علت را صریح می‌گوید.
2. اگر باز هم نشد، در **تنظیمات → شبکه‌های محدود** یک پروکسی بالادست `http://` یا `socks5://host:port`
   بگذارید؛ فقط برای ورود، فهرست سرورها و درخواست توکن استفاده می‌شود، نه برای ترافیک شما.
3. اگر handshake قطع می‌شود، **Fragment TLS handshake** و **Fragment TLS records** را روشن کنید.
4. DNS پیش‌فرض DNS over HTTPS از داخل تونل است؛ اگر IPv6 خاموش است، استراتژی DNS خودکار `ipv4_only` می‌شود.

**محدودیت‌ها:** سرورهای موزیلا فقط پورت‌های TCP 80، 443، 8080، 8443 و UDP 80، 443، 3478، 8080،
8443 و 49152–65534 را عبور می‌دهند. ایمیل و SSH (جز git روی 443) عبور نمی‌کند. کیل‌سوئیچ در اندروید وجود ندارد.

**مجوز:** GPL-3.0 (یا هر نسخهٔ بالاتر) — [LICENSE](LICENSE). فاکسیفای وابسته به موزیلا نیست؛ «Firefox» و «Mozilla» علامت‌های تجاری بنیاد موزیلا هستند.
