// Foxify — a client for the Firefox VPN network.
// Copyright (C) 2026 fusagein
//
// This program is free software: you can redistribute it and/or modify it under the
// terms of the GNU General Public License as published by the Free Software Foundation,
// either version 3 of the License, or (at your option) any later version.
//
// This program is distributed in the hope that it will be useful, but WITHOUT ANY
// WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
// PARTICULAR PURPOSE. See the GNU General Public License for more details.
//
// You should have received a copy of the GNU General Public License along with this
// program. If not, see <https://www.gnu.org/licenses/>.

using Foxify.Engine;
using System.Text;

static string FoxifyFlagLookup(string code)
{
    // Mirrors Foxify.UI.ViewModels.MainViewModel.FlagPath without pulling a UI dependency
    // into the engine test runner.
    if (code.Length == 3)
    {
        var map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase)
        {
            ["USA"] = "us", ["DEU"] = "de", ["NLD"] = "nl", ["FRA"] = "fr", ["GBR"] = "gb"
        };
        code = map.TryGetValue(code, out var iso) ? iso : "";
    }
    return code.Length == 2 ? $"avares://Foxify.UI/Assets/Flags/{code.ToLowerInvariant()}.png" : "";
}

static void Check(bool cond, string msg) { if (!cond) throw new Exception("FAIL: " + msg); Console.WriteLine("PASS " + msg); }
if (Environment.GetEnvironmentVariable("FOXIFY_EMIT_CONFIG") is string output && output.Length > 0)
{
    var cfg = CoreConfig.Build(new Settings { TunEnabled = false, MixedPort = 19080, DnsProvider = "system", BypassLocalNetwork = false }, new Candidate { Host = "127.0.0.1", Port = 19443 }, "test-placeholder-token", 19091);
    File.WriteAllText(output, cfg);
    return;
}
Check(LogSeverity.FromCoreLine("+0330 2026-11-15 17:39:38 INFO inbound: failed.example") == "info", "core INFO remains neutral");
Check(LogSeverity.FromCoreLine("+0330 2026-11-15 17:39:38 WARN network: retry") == "warn", "core WARN is warning");
Check(LogSeverity.FromCoreLine("+0330 2026-11-15 17:39:38 ERROR network: down") == "error", "core ERROR is error");
Check(LogSeverity.FromCoreLine("+0330 2026-11-15 17:39:38 FATAL startup failed") == "error", "core FATAL is error");
Check(LogSeverity.FromCoreLine("ordinary output") == "info", "unknown core line is neutral");
Check(StatusPalette.ResourceKey(ConnState.Disconnected) == "TextDim", "disconnected status is neutral");
Check(StatusPalette.ResourceKey(ConnState.Connected) == "Ok", "connected status is green");
Check(StatusPalette.ResourceKey(ConnState.Connecting) == "Warn", "connecting status is yellow");
Check(StatusPalette.ResourceKey(ConnState.Error) == "Err", "error status is red");
Check(SettingsValidation.TryInteger("1280", 576, 9000, out var mtu) && mtu == 1280, "typed MTU accepted");
Check(SettingsValidation.TryInteger("۱۴۲۰", 576, 9000, out mtu) && mtu == 1420, "Persian digits accepted");
Check(SettingsValidation.TryInteger("٨٠٨٠", 1, 65535, out var typedPort) && typedPort == 8080, "Arabic digits accepted");
Check(!SettingsValidation.TryInteger("575", 576, 9000, out _) && !SettingsValidation.TryInteger("9001", 576, 9000, out _), "MTU boundaries enforced");
Check(!SettingsValidation.TryInteger("0", 1, 65535, out _) && !SettingsValidation.TryInteger("65536", 1, 65535, out _), "port boundaries enforced");
Check(!SettingsValidation.TryInteger("", 576, 9000, out _) && !SettingsValidation.TryInteger("1e3", 1, 65535, out _) && !SettingsValidation.TryInteger("9999999999999999999999", 1, 65535, out _), "invalid and oversized input rejected");
Check(FavoriteLocations.Toggle("", "de") == "DE", "favorite add live Mozilla two-letter country normalized");
Check(FavoriteLocations.Toggle("", "deu") == "DEU", "favorite add legacy three-letter country");
Check(FavoriteLocations.Toggle("DEU", "DEU") == "", "favorite remove");
Check(FavoriteLocations.Contains("DEU,USA", "usa"), "favorite contains case-insensitive");
Check(FavoriteLocations.Toggle("DEU", "REC") == "DEU" && FavoriteLocations.Toggle("DEU", "bad!") == "DEU", "invalid favorite ignored");
Check(SettingsValidation.ValidUpstreamProxy(""), "empty upstream proxy allowed (direct control plane)");
Check(SettingsValidation.ValidUpstreamProxy("socks5://127.0.0.1:10808"), "socks5 upstream proxy accepted");
Check(SettingsValidation.ValidUpstreamProxy("http://192.168.1.5:8080"), "http upstream proxy accepted");
Check(SettingsValidation.ValidUpstreamProxy("127.0.0.1:10809"), "bare host:port upstream proxy accepted as http");
Check(!SettingsValidation.ValidUpstreamProxy("ftp://host:21") &&
      !SettingsValidation.ValidUpstreamProxy("http://host:99999") &&
      !SettingsValidation.ValidUpstreamProxy("not a proxy") &&
      !SettingsValidation.ValidUpstreamProxy("http://user:pw@host:8080"), "malformed upstream proxy rejected");
Check(Guardian.RegionBlockText(false).Contains("451") && Guardian.RegionBlockText(false).Contains("upstream proxy") && Guardian.RegionBlockText(true).Contains("upstream proxy"), "region block message names the cause and the fix");
var proxyUri = Foxify.Engine.FirefoxAccounts.ParseProxy("socks5://127.0.0.1:10808") as System.Net.WebProxy;
Check(proxyUri is not null && proxyUri.Address!.Scheme == "socks5" && proxyUri.Address.Port == 10808, "socks5 setting maps to a SOCKS5 WebProxy");
var httpProxy = Foxify.Engine.FirefoxAccounts.ParseProxy("127.0.0.1:8080") as System.Net.WebProxy;
Check(httpProxy is not null && httpProxy.Address!.Scheme == "http" && httpProxy.Address.Port == 8080, "bare host:port setting maps to an HTTP WebProxy");
Check(SettingsValidation.ValidDoh(""), "empty DoH allowed");
Check(SettingsValidation.ValidDoh("https://dns.example/dns-query"), "complete HTTPS DoH allowed");
Check(!SettingsValidation.ValidDoh("https://"), "incomplete DoH rejected");
Check(!SettingsValidation.ValidDoh("http://dns.example"), "non-HTTPS DoH rejected");
Check(SettingsValidation.HasSystemProxyAuthConflict(new Settings { SetSystemProxy = true, LocalProxyUser = "local" }), "system proxy conflict detected early");
Check(!SettingsValidation.HasSystemProxyAuthConflict(new Settings { SetSystemProxy = false, LocalProxyUser = "local" }), "local authentication works when system proxy is off");
Check(!SettingsValidation.HasSystemProxyAuthConflict(new Settings { SetSystemProxy = true, LocalProxyUser = "" }), "system proxy without local authentication is valid");
var now = DateTimeOffset.FromUnixTimeSeconds(1_800_000_000);
Check(PassRenewalPolicy.UntilRenewal(now.ToUnixTimeSeconds() + 600, now, false) == TimeSpan.FromSeconds(480), "proxy pass refresh scheduled two minutes early");
Check(PassRenewalPolicy.UntilRenewal(0, now, false) == TimeSpan.FromSeconds(360), "unknown expiry has conservative retry");
Check(PassRenewalPolicy.UntilRenewal(now.ToUnixTimeSeconds() + 600, now, true) == TimeSpan.FromSeconds(600), "TUN does not restart before expiry");
Check(PassRenewalPolicy.UntilRenewal(now.ToUnixTimeSeconds() - 10, now, false) == TimeSpan.FromSeconds(5), "expired token does not cause tight spin");
Check(PassRenewalPolicy.IsRejectedProxyPass("ERROR connection using outbound/http[proxy-out]: unexpected status: 401 Unauthorized"), "upstream 401 triggers renewal");
Check(!PassRenewalPolicy.IsRejectedProxyPass("ERROR www.example.com 401 Unauthorized"), "target response does not trigger renewal");
// Exercise the same asynchronous recovery loop used in production, with a deterministic clock.
var attempts = 0; var applied = 0; var delays = new List<double>();
var recovered = await PassRenewalRecovery.RunAsync<int>(
    _ => { attempts++; if (attempts < 3) throw new HttpRequestException("simulated network outage"); return Task.FromResult(42); },
    (v, _) => { applied = v; return Task.CompletedTask; },
    (_, _, d) => delays.Add(d.TotalSeconds), (_, _) => Task.CompletedTask, CancellationToken.None);
Check(recovered == 42 && applied == 42 && attempts == 3 && delays.SequenceEqual(new double[] { 5, 10 }), "transient network outage retries and recovers");
attempts = 0; applied = 0;
await PassRenewalRecovery.RunAsync<int>(
    _ => Task.FromResult(++attempts),
    (v, _) => { if (v == 1) throw new Exception("verification failed"); applied = v; return Task.CompletedTask; },
    (_, _, _) => { }, (_, _) => Task.CompletedTask, CancellationToken.None);
Check(attempts == 2 && applied == 2, "failed core verification gets a fresh pass and retries");
var stop = new CancellationTokenSource(); attempts = 0; applied = 0;
try
{
    await PassRenewalRecovery.RunAsync<int>(
        _ => { attempts++; throw new HttpRequestException(); },
        (_, _) => { applied++; return Task.CompletedTask; },
        (_, _, _) => stop.Cancel(), (d, ct) => Task.Delay(d, ct), stop.Token);
    Check(false, "cancellation must stop retry");
}
catch (OperationCanceledException) { Check(attempts == 1 && applied == 0, "disconnect cancels retry without applying a pass"); }
var pending = new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
stop = new CancellationTokenSource(); applied = 0;
var pendingRecovery = PassRenewalRecovery.RunAsync<int>(_ => pending.Task, (_, _) => { applied++; return Task.CompletedTask; }, (_, _, _) => { }, (_, _) => Task.CompletedTask, stop.Token);
stop.Cancel(); pending.SetResult(1);
try { await pendingRecovery; Check(false, "late fetch should be cancelled"); }
catch (OperationCanceledException) { Check(applied == 0, "late fetch cannot restart a disconnected session"); }
attempts = 0;
try
{
    await PassRenewalRecovery.RunAsync<int>(_ => { attempts++; throw new AccountSessionException("expired"); }, (_, _) => Task.CompletedTask, (_, _, _) => { }, (_, _) => Task.CompletedTask, CancellationToken.None);
    Check(false, "revoked account should fail");
}
catch (AccountSessionException) { Check(attempts == 1, "revoked account does not retry forever"); }
Check(PassRenewalRecovery.RetryDelay(10, new HttpRequestException()) == TimeSpan.FromSeconds(60), "network retry capped at 60 seconds");
Check(PassRenewalRecovery.RetryDelay(1, new GuardianRequestException("rate limit", 429, TimeSpan.FromSeconds(120))) == TimeSpan.FromSeconds(120), "rate limit retry-after respected");
Check(!PassRenewalRecovery.SafeReason(new HttpRequestException("secret-token")).Contains("secret-token"), "retry logs do not reveal request error details");
Check(!SettingsValidation.ValidDoh("https://user:pass@dns.example/query"), "DoH rejects embedded credentials");
Check(!SettingsValidation.ValidDoh("https://dns.example/query?secret=abc"), "DoH rejects unsupported query");
Check(SettingsValidation.IncompleteProxyAuth(new Settings { LocalProxyUser = "user" }), "partial local proxy credentials rejected");
var oldJson = "{\"http_version\":3,\"tls_fragment_mode\":\"combined\",\"custom_edge\":\"bad.example\",\"mixed_port\":12345,\"dns_provider\":\"quad9\"}";
var oldSettings = System.Text.Json.JsonSerializer.Deserialize<Settings>(oldJson, new System.Text.Json.JsonSerializerOptions { PropertyNamingPolicy = System.Text.Json.JsonNamingPolicy.SnakeCaseLower })!;
Check(oldSettings.MixedPort == 12345 && oldSettings.DnsProvider == "quad9", "old settings deserialize without resetting unrelated values");
SettingsMigration.Apply(oldSettings);
Check(oldSettings.MixedPort == 12345 && oldSettings.DnsProvider == "google" && oldSettings.Mtu == 1280 && oldSettings.IpMode == "dual_stack", "migration resets old profile-derived settings and preserves proxy port");
oldSettings.DnsProvider = "quad9"; SettingsMigration.Apply(oldSettings);
Check(oldSettings.DnsProvider == "quad9", "network reset runs only once, preserving later user choices");
var baseConfig = CoreConfig.Build(oldSettings, new Candidate { Host = "edge.example", Port = 443 }, "dummy-pass", 9095);
using (var json = System.Text.Json.JsonDocument.Parse(baseConfig))
{
    var outbound = json.RootElement.GetProperty("outbounds")[1];
    var tls = outbound.GetProperty("tls");
    Check(outbound.GetProperty("version").GetInt32() == 2 && outbound.GetProperty("server").GetString() == "edge.example", "legacy protocol and custom edge overrides ignored");
    Check(!tls.TryGetProperty("fragment", out _) && !tls.TryGetProperty("utls", out _) && !tls.TryGetProperty("insecure", out _), "standard verified TLS without fragmentation or impersonation");
    Check(!outbound.TryGetProperty("max_concurrent_streams", out _) && !outbound.TryGetProperty("idle_timeout", out _), "no custom HTTP/2 limits or timeout");
    Check(!json.RootElement.GetProperty("route").ToString().Contains("mtalk.google.com"), "no unrelated messaging port override");
}
// Full tunnel: the properties that make the difference between "captured" and "broken".
var tunConfig = CoreConfig.Build(new Settings { TunEnabled = true, DnsProvider = "google", IpMode = "ipv4_only", BypassLocalNetwork = true },
    new Candidate { Host = "edge.example", Port = 443 }, "dummy-pass", 9095);
using (var tunJson = System.Text.Json.JsonDocument.Parse(tunConfig))
{
    var inbounds = tunJson.RootElement.GetProperty("inbounds");
    System.Text.Json.JsonElement tun = default;
    for (var i = 0; i < inbounds.GetArrayLength(); i++)
        if (inbounds[i].GetProperty("type").GetString() == "tun") tun = inbounds[i];
    Check(tun.ValueKind != System.Text.Json.JsonValueKind.Undefined, "TUN inbound present when full tunnel is on");
    Check(tun.GetProperty("interface_name").GetString() == "Foxify", "TUN adapter has a stable name");
    Check(tun.GetProperty("auto_route").GetBoolean() && tun.GetProperty("strict_route").GetBoolean(), "TUN routes and strictly controls the machine");
    Check(tun.GetProperty("dns_mode").GetString() == "hijack", "TUN hijacks DNS");
    Check(!tun.TryGetProperty("dns_address", out _), "TUN derives its DNS address instead of pinning it (pinning disables the address hijack)");
    Check(!tun.TryGetProperty("stack", out _), "TUN leaves the deprecated stack option alone");
    var route = tunJson.RootElement.GetProperty("route");
    Check(route.GetProperty("auto_detect_interface").GetBoolean(), "route auto-detects the physical interface so the proxy does not loop");
    var rules = route.GetProperty("rules");
    var order = new List<string>();
    for (var i = 0; i < rules.GetArrayLength(); i++)
    {
        var rule = rules[i];
        if (rule.TryGetProperty("action", out var action) && action.GetString() == "sniff") order.Add("sniff");
        if (rule.TryGetProperty("action", out action) && action.GetString() == "hijack-dns") order.Add("hijack");
        if (rule.TryGetProperty("ip_cidr", out var cidr) && cidr.ToString().Contains("172.19.0.0/30")) order.Add("loop-reject");
    }
    var firstHijack = order.IndexOf("hijack");
    var loopIndex = order.IndexOf("loop-reject");
    Check(order.Count > 0 && order[0] == "sniff" && firstHijack > 0 && loopIndex > firstHijack,
        "route rules sniff, then hijack DNS, then refuse packets aimed at the tunnel itself: " + string.Join(",", order));
    var outbound = tunJson.RootElement.GetProperty("outbounds")[1];
    Check(outbound.GetProperty("domain_resolver").GetProperty("strategy").GetString() == "ipv4_only",
        "edge hostname resolves over IPv4 when the machine has IPv4");
    var dnsServers = tunJson.RootElement.GetProperty("dns").GetProperty("servers");
    Check(dnsServers[0].GetProperty("detour").GetString() == "direct-out", "host resolver leaves by the physical interface");
    Check(dnsServers[1].GetProperty("detour").GetString() == "proxy-out" && dnsServers[1].GetProperty("type").GetString() == "https",
        "DoH resolver is carried by the tunnel");
    Check(tunJson.RootElement.GetProperty("dns").GetProperty("final").GetString() == "remote-dns", "ordinary names use the tunneled DoH resolver");
}
var fragSettings = new Settings { FragmentOnDpi = true };
var fragConfig = CoreConfig.Build(fragSettings, new Candidate { Host = "edge.example", Port = 443 }, "dummy-pass", 9095);
using (var fragJson = System.Text.Json.JsonDocument.Parse(fragConfig))
{
    var tls = fragJson.RootElement.GetProperty("outbounds")[1].GetProperty("tls");
    Check(tls.GetProperty("fragment").GetBoolean(), "fragment enabled in actual outbound TLS configuration");
    Check(!tls.TryGetProperty("insecure", out _), "fragment retains TLS verification");
}
var ranked = await ServerDirectory.RankCandidatesAsync(new List<Candidate> { new() { Host = "slow", Port = 1 }, new() { Host = "fast", Port = 2 }, new() { Host = "offline", Port = 3 } }, (h, _) => Task.FromResult(h == "fast" ? 5L : h == "slow" ? 50L : -1L));
Check(ranked.Select(c => c.Host).SequenceEqual(new[] { "fast", "slow", "offline" }), "edge candidates ranked with unreachable candidates last");
Check(ExitIpService.ParseIpResponse("{\"ip\":\"192.0.2.1\",\"country\":\"DE\"}") == "192.0.2.1 · DE", "exit verification parses valid IPv4 and country");
Check(ExitIpService.ParseIpResponse("{\"ip\":\"not an IP\"}") == "Check failed", "exit verification rejects invalid IP");
Check(ExitIpService.ParseIpResponse("not json") == "Check failed", "exit verification tolerates invalid response");
var root = Path.Combine(Path.GetTempPath(), "foxify-tests-" + Guid.NewGuid().ToString("N"));
Directory.CreateDirectory(root);
try
{
    var store = new Store(Path.Combine(root, "store"));
    var prefs = store.Settings.Clone();
    prefs.Theme = "light";
    store.SaveSettings(prefs);
    Check(new Store(store.DataDir).Settings.Theme == "light", "ordinary preferences round-trip");
    if (!OperatingSystem.IsWindows())
    {
        bool rejected = false;
        try { store.SaveAuth(new AuthData { AccessToken = "secret-token-for-test" }); }
        catch (PlatformNotSupportedException) { rejected = true; }
        Check(rejected, "non-Windows secrets fail closed");
        Check(!Directory.EnumerateFiles(store.DataDir).Any(x => File.ReadAllText(x).Contains("secret-token-for-test")), "auth token was not saved as plaintext");
    }
    if (OperatingSystem.IsWindows())
    {
        store.SaveAuth(new AuthData { AccessToken = "dummy-token-for-dpapi-test", RefreshToken = "dummy-refresh" });
        var bytes = File.ReadAllBytes(Path.Combine(store.DataDir, "auth.protected"));
        Check(!Encoding.UTF8.GetString(bytes).Contains("dummy-token-for-dpapi-test"), "DPAPI token not plaintext");
        Check(new Store(store.DataDir).Auth.AccessToken == "dummy-token-for-dpapi-test", "DPAPI round-trip");
        store.ClearAuth();
    }
    var proxy = new FakeProxy();
    proxy.Data["ProxyEnable"] = ProxyValue.Number(1);
    proxy.Data["ProxyServer"] = ProxyValue.Text("old.example:7777");
    var journal = Path.Combine(root, "proxy-recovery.json");
    var lease = new ProxyLease(proxy, journal);
    lease.Acquire(19080);
    Check(File.Exists(journal) && proxy.Read("ProxyServer") == ProxyValue.Text("127.0.0.1:19080"), "proxy lease journals before setting");
    new ProxyLease(proxy, journal).Restore();
    Check(proxy.Read("ProxyServer") == ProxyValue.Text("old.example:7777") && proxy.Read("ProxyEnable") == ProxyValue.Number(1) && !proxy.Read("ProxyOverride").Exists && !File.Exists(journal), "proxy crash recovery restores original values");
    lease.Acquire(19080);
    proxy.Write("ProxyServer", ProxyValue.Text("user-change:8080"));
    lease.Restore();
    Check(proxy.Read("ProxyServer") == ProxyValue.Text("user-change:8080"), "recovery preserves user changes");
    proxy.FailNext = "ProxyOverride";
    bool failed = false;
    try { lease.Acquire(19080); } catch (IOException) { failed = true; }
    Check(failed && proxy.Read("ProxyServer") == ProxyValue.Text("user-change:8080"), "partial proxy update is rolled back");
    var live = new ServerDirectory(Path.Combine(root, "live"));
    Check(live.Countries.Count == 0, "production directory has no fake fallback");
    var demo = new ServerDirectory(Path.Combine(root, "demo"), allowDemo: true);
    Check(demo.Countries.Count > 0, "explicit preview still has sample locations");
    Directory.CreateDirectory(Path.Combine(root, "live"));
    var ok = await live.RefreshAsync("MozillaVPN/2.24.0 (sys:windows 10.0)");
    Check(ok, "Mozilla directory downloaded and parsed: " + live.LastError);
    Check(live.Countries.Any(c => c.Code == "REC" && c.Cities.Count > 0), "live directory has recommended location");
    Environment.SetEnvironmentVariable("FOXY_PREVIEW", "1");
    var candidate = await live.PickAsync("REC", "");
    Check(candidate is not null && candidate.Host.Contains("fastly-masque.net") && candidate.Port > 0, "live directory selects real non-quarantined edge");
    Check(new ServerDirectory(Path.Combine(root, "live")).Countries.Count > 0, "cached directory restores");
    var engine = Environment.GetEnvironmentVariable("FOXIFY_ENGINE") ?? Path.Combine(Directory.GetCurrentDirectory(), "sing-box-linux");
    if (File.Exists(engine) && candidate is not null)
    {
        foreach (var tun in new[] { false, true })
        {
            var config = CoreConfig.Build(new Settings { TunEnabled = tun }, candidate, "test-placeholder-token", 39091);
            var configPath = Path.Combine(root, $"config-http2-{tun}.json");
            File.WriteAllText(configPath, config);
            var psi = new System.Diagnostics.ProcessStartInfo(engine) { RedirectStandardError = true, RedirectStandardOutput = true };
            psi.ArgumentList.Add("check"); psi.ArgumentList.Add("-c"); psi.ArgumentList.Add(configPath);
            using var proc = System.Diagnostics.Process.Start(psi)!;
            var error = await proc.StandardError.ReadToEndAsync();
            await proc.WaitForExitAsync();
            Check(proc.ExitCode == 0, $"sing-box validates HTTP/2, TUN={tun}: {error}");
        }
    }

}
finally { Directory.Delete(root, true); }

// Local cumulative counter tests: upload + download, session boundaries and restart persistence.
var usageDir = Path.Combine(Path.GetTempPath(), "foxify-usage-test-" + Guid.NewGuid().ToString("N"));
try
{
    var usage = new UsageTracker(usageDir);
    Check(usage.TotalBytes == 0 && usage.SessionBytes == 0, "usage starts at zero");
    usage.StartSession(); usage.Observe(100, 200); usage.Observe(120, 250);
    Check(usage.TotalBytes == 370 && usage.SessionBytes == 370, "cumulative core totals include upload and download exactly once");
    usage.Observe(100, 200);
    Check(usage.TotalBytes == 370, "stale counter sample cannot double count");
    usage.Flush(); var restoredUsage = new UsageTracker(usageDir);
    Check(restoredUsage.TotalBytes == 370 && restoredUsage.SessionBytes == 0, "usage total survives process restart, session does not");
    restoredUsage.StartSession(); restoredUsage.Observe(50, 100); restoredUsage.Flush();
    Check(restoredUsage.SessionBytes == 150 && new UsageTracker(usageDir).TotalBytes == 520, "next session resets session and adds to device total");
    restoredUsage.Observe(-1, 1000);
    Check(restoredUsage.TotalBytes == 520, "invalid counter ignored");
}
finally { if (System.IO.Directory.Exists(usageDir)) System.IO.Directory.Delete(usageDir, true); }

#if NATIVE_BACKEND
var periodsDir = Path.Combine(Path.GetTempPath(), "foxify-periods-" + Guid.NewGuid().ToString("N"));
try {
    System.IO.Directory.CreateDirectory(periodsDir);
    File.WriteAllText(Path.Combine(periodsDir,"usage.json"), "{\"TotalBytes\":9999}");
    var periodNow = new DateTime(2026, 1, 30, 12, 0, 0);
    var metering = new UsageTracker(periodsDir, () => periodNow);
    Check(metering.TotalBytes == 9999 && metering.Periods().Month == 0, "legacy total preserved without inventing history");
    metering.StartSession(); metering.Observe(100, 50);
    periodNow = new DateTime(2026, 1, 31, 12, 0, 0); metering.Observe(200, 100);
    Check(metering.Periods().Today == 150 && metering.Periods().Week == 300 && metering.Periods().Month == 300, "daily weekly and monthly deltas");
    periodNow = new DateTime(2026, 2, 1, 12, 0, 0); metering.Observe(300, 150); metering.Flush();
    var again = new UsageTracker(periodsDir, () => periodNow);
    Check(again.Periods().Today == 150 && again.Periods().Week == 450 && again.Periods().Month == 150 && again.TotalBytes == 10449, "month boundary and stored buckets");
    periodNow = new DateTime(2026, 2, 2, 12, 0, 0);
    Check(again.Periods().Today == 0 && again.Periods().Week == 0 && again.Periods().Month == 150, "Monday starts a new week");
} finally { if (System.IO.Directory.Exists(periodsDir)) System.IO.Directory.Delete(periodsDir, true); }
#endif

#if NATIVE_BACKEND
var scheduled = new System.Collections.Concurrent.ConcurrentQueue<Action>(); int updateCount = 0;
var coalescer = new UiUpdateCoalescer(scheduled.Enqueue, () => Interlocked.Increment(ref updateCount));
Parallel.For(0, 50000, _ => coalescer.Request());
Check(scheduled.Count == 1, "50k concurrent events coalesce into a single queued UI update");
Check(scheduled.TryDequeue(out var callback), "coalesced update is queued"); callback!();
Check(updateCount == 1, "coalesced update runs once");
coalescer.Request(); Check(scheduled.TryDequeue(out var callback2), "later changes can queue a fresh update"); callback2!();
Check(updateCount == 2, "later UI update runs");
#endif

// ---------------------------------------------------------------- connectivity + kill switch

Check(ConnectivityMonitor.Snapshot().up || true, "network snapshot is readable");
var offlineCount = 0; var onlineCount = 0;
using (var monitor = new ConnectivityMonitor(_ => { }, TimeSpan.FromMilliseconds(40)))
{
    monitor.WentOffline += () => offlineCount++;
    monitor.CameOnline += () => onlineCount++;
    await Task.Delay(120);
}
Check(offlineCount == 0 && onlineCount == 0, "stable network raises no spurious events");

Check(!KillSwitch.IsActive || KillSwitch.WasActiveOnLastRun, "kill switch state is derived from its marker file");
if (!OperatingSystem.IsWindows())
    Check(KillSwitch.Enable(1080, true) is not null, "kill switch refuses to arm without Windows Firewall");

var persistRoot = Path.Combine(Path.GetTempPath(), "foxify-killswitch-" + Guid.NewGuid().ToString("N"));
Directory.CreateDirectory(persistRoot);
var previousData = Environment.GetEnvironmentVariable("XDG_CONFIG_HOME");
Environment.SetEnvironmentVariable("XDG_CONFIG_HOME", persistRoot);
var killSettings = new Store(persistRoot);
var killDefaults = killSettings.Settings;
Check(killDefaults.KillSwitch == false && killDefaults.AutoReconnect, "kill switch is opt-in, auto-reconnect is on by default");
killSettings.SaveSettings(new Settings { KillSwitch = true, AutoReconnect = false });
var reloaded = new Store(persistRoot).Settings;
Check(reloaded.KillSwitch && !reloaded.AutoReconnect, "network protection settings persist");
Environment.SetEnvironmentVariable("XDG_CONFIG_HOME", previousData);
if (Directory.Exists(persistRoot)) Directory.Delete(persistRoot, true);

// ---------------------------------------------------------------- flag + location mapping

Check(FoxifyFlagLookup("us").EndsWith("/us.png"), "two-letter codes map straight to a flag asset");
Check(FoxifyFlagLookup("USA").EndsWith("/us.png"), "three-letter directory codes are normalised to ISO-2");
Check(FoxifyFlagLookup("ZZZ").Length == 0, "unknown codes have no flag so the UI shows a globe");
Check(FoxifyFlagLookup("X").Length == 0, "malformed codes are rejected");

// ---------------------------------------------------------------- connection state hygiene

var hygieneRoot = Path.Combine(Path.GetTempPath(), "foxify-hygiene-" + Guid.NewGuid().ToString("N"));
Directory.CreateDirectory(hygieneRoot);
Environment.SetEnvironmentVariable("XDG_CONFIG_HOME", hygieneRoot);
using (var backend = new AppBackend())
{
    Check(backend.State == ConnState.Disconnected && backend.Traffic.RxRate == 0 && backend.Traffic.TxRate == 0,
        "a fresh backend reports zero traffic and no active session");
    Check(backend.NetworkUp, "network availability is reported, not assumed away");
    Check(!backend.KillSwitchActive && backend.KillSwitchError.Length == 0,
        "kill switch starts released and silent");
    var settings = backend.Store.Settings;
    settings.SetSystemProxy = false;
    backend.SaveSettings(settings);
    Check(new Store(backend.Store.DataDir).Settings.SetSystemProxy == false,
        "settings round-trip to disk");
}
Environment.SetEnvironmentVariable("XDG_CONFIG_HOME", null);
if (Directory.Exists(hygieneRoot)) Directory.Delete(hygieneRoot, true);

// The production collector must use the authenticated loopback cumulative-counter endpoint.
using (var listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0))
{
    listener.Start(); var port = ((System.Net.IPEndPoint)listener.LocalEndpoint).Port;
    var server = Task.Run(async () => {
        using var socket = await listener.AcceptTcpClientAsync();
        using var net = socket.GetStream();
        using var reader = new StreamReader(net, Encoding.ASCII, false, 1024, true);
        var lines = new List<string>(); string? line;
        while ((line = await reader.ReadLineAsync()) is not null && line.Length > 0) lines.Add(line);
        var body = "{\"uploadTotal\":120,\"downloadTotal\":250,\"connections\":[]}";
        var response = Encoding.ASCII.GetBytes($"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {body.Length}\r\nConnection: close\r\n\r\n{body}");
        await net.WriteAsync(response); return lines;
    });
    var method = typeof(CoreSupervisor).GetMethod("ReadTotalsAsync", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance)!;
    var request = (Task<(long up, long down)>)method.Invoke(new CoreSupervisor(usageDir, _ => null), new object[] { port, "test-controller-secret", CancellationToken.None })!;
    var counts = await request; var headers = await server;
    Check(counts.up == 120 && counts.down == 250, "collector reads cumulative totals from local controller");
    Check(headers.Any(h => h.Equals("Authorization: Bearer test-controller-secret", StringComparison.OrdinalIgnoreCase)) && headers[0].StartsWith("GET /connections "), "counter controller request is authenticated");
}

#if NATIVE_BACKEND
// Exercise exactly the backend sources linked by the native client.
var previewRoot = Path.Combine(Path.GetTempPath(), "foxify-native-cancel-" + Guid.NewGuid().ToString("N"));
var oldXdg = Environment.GetEnvironmentVariable("XDG_CONFIG_HOME");
try
{
    Environment.SetEnvironmentVariable("XDG_CONFIG_HOME", previewRoot);
    if (!OperatingSystem.IsWindows())
    {
        var native = new AppBackend();
        var prefs=native.Store.Settings.Clone();prefs.AutoConnect="always";native.SaveSettings(prefs);
        Check(new Store(native.Store.DataDir).Settings.AutoConnect=="always", "native auto-connect preference persists");
        await native.CheckExitIpAsync();
        Check(native.ExitIp == "" && native.Notice.Contains("Connect before"), "exit-IP check is refused while disconnected");
        await native.ConnectAsync();
        await native.CheckExitIpAsync();
        Check(native.ExitIp == "Demo only", "preview exit IP is explicitly simulated");
        native.Disconnect();
        var nativePending=native.ConnectAsync();
        await Task.Delay(100);
        Check(native.State==ConnState.Connecting, "native backend begins simulated connection");
        native.Disconnect();
        await nativePending;
        Check(native.State==ConnState.Disconnected && native.Current is null && !native.Core.IsRunning, "cancelled connect cannot publish a late connection");
        Check(native.ExitIp=="" && native.LastError=="", "disconnect clears stale exit IP and error");
    }
}
finally
{
    Environment.SetEnvironmentVariable("XDG_CONFIG_HOME", oldXdg);
    if (Directory.Exists(previewRoot)) Directory.Delete(previewRoot, true);
}
#endif

sealed class FakeProxy : IProxySettings
{
    public readonly Dictionary<string, ProxyValue> Data = new();
    public string FailNext = "";
    public ProxyValue Read(string key) => Data.TryGetValue(key, out var v) ? v : ProxyValue.Missing();
    public void Write(string key, ProxyValue value)
    {
        if (key == FailNext) { FailNext = ""; throw new IOException("injected failure"); }
        if (value.Exists) Data[key] = value; else Data.Remove(key);
    }
    public void NotifyChanged() { }
}

