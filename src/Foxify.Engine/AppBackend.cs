using System;
using System.Collections.Generic;
using System.Collections.Concurrent;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;

namespace Foxify.Engine;

/// <summary>Process-wide backend: settings, account, Guardian, server list, tunnel.</summary>
public sealed class AppBackend
{
    /// <summary>Resolves embedded runtime assets (core/sing-box.exe, core/wintun.dll).</summary>
    public static Func<string, Stream?>? AssetResolver { get; set; }

    public Store Store { get; }
    public FirefoxAccounts Fxa { get; }
    public Guardian Guardian { get; }
    public ServerDirectory Directory { get; }
    public CoreSupervisor Core { get; }
    public UsageTracker Usage { get; }

    public event Action<LogEntry>? LogAdded;
    public event Action? Changed;

    public ConnState State { get; private set; } = ConnState.Disconnected;
    public string Notice { get; private set; } = "";
    public string LastError { get; private set; } = "";
    public string ExitIp { get; private set; } = "";
    public Candidate? Current { get; private set; }
    public TrafficSnapshot Traffic { get; private set; } = new();
    public List<LogEntry> Logs { get; } = new();
    public List<ServerRow> Servers { get; private set; } = new();
    public ConcurrentDictionary<string, string> Pings { get; } = new();
    public string SelectedCountry { get; set; } = "REC";
    public string SelectedCity { get; set; } = "";
    public string VerificationMethod { get; private set; } = "email";
    public bool IsPreview { get; } = !OperatingSystem.IsWindows();
    private readonly SemaphoreSlim _connectGate = new(1, 1);
    private ProxyLease? _proxyLease;
    private readonly object _renewalLock = new();
    private CancellationTokenSource? _renewalCancellation;
    private SemaphoreSlim? _renewalSignal;

    private int _generation;
    private int _startingEdges;
    private Timer? _previewTimer;
    private long _previewSeconds;
    private readonly Random _rnd = new();
    private long _lastGatewayHintTicks;

    public AppBackend()
    {
        Store = new Store();
        Usage = new UsageTracker(Store.DataDir);
        Fxa = new FirefoxAccounts(Store);
        Guardian = new Guardian(Fxa);
        Directory = new ServerDirectory(Store.DataDir, allowDemo: IsPreview);
        Core = new CoreSupervisor(Store.DataDir, n => AssetResolver?.Invoke(n));
        if (OperatingSystem.IsWindows())
        {
            _proxyLease = new ProxyLease(new WindowsProxySettings(), System.IO.Path.Combine(Store.DataDir, "proxy-recovery.json"));
            _proxyLease.Restore();
        }
        Core.Log += e =>
        {
            AddLog(e.Level, e.Message);
            if (PassRenewalPolicy.IsRejectedProxyPass(e.Message)) SignalPassRejected();
            if (e.Message.Contains("unexpected status: 502", StringComparison.OrdinalIgnoreCase))
            {
                long now = DateTime.UtcNow.Ticks, last = Interlocked.Read(ref _lastGatewayHintTicks);
                if (now - last > TimeSpan.FromMinutes(1).Ticks && Interlocked.CompareExchange(ref _lastGatewayHintTicks, now, last) == last)
                    AddLog("warn", "Upstream proxy returned 502 for a destination. Try another VPN location and compare another destination; if only one port or domain fails it may be blocked or unavailable upstream. This does not confirm a local authentication or DNS problem.");
            }
        };
        Core.Traffic += t => { if (!IsPreview) Usage.Observe(t.TotalUpload, t.TotalDownload); Traffic = t; Changed?.Invoke(); };
        Core.Exited += reason =>
        {
            if (Volatile.Read(ref _startingEdges) == Volatile.Read(ref _generation) && Volatile.Read(ref _startingEdges) != 0)
            {
                AddLog("warn", "Edge stopped during connection; checking remaining candidates.");
                return;
            }
            if (State == ConnState.Connected || State == ConnState.Connecting)
            {
                Interlocked.Increment(ref _generation);
                CancelPassRenewal();
                try { _proxyLease?.Restore(); } catch (Exception ex) { AddLog("error", "Proxy restore failed: " + ex.Message); }
                Usage.Flush();
                LastError = reason;
                State = ConnState.Error;
                AddLog("error", reason);
                Changed?.Invoke();
            }
        };
        SelectedCountry = Store.Settings.CountryCode;
        SelectedCity = Store.Settings.CityCode;
        RefreshRows();

        if (!OperatingSystem.IsWindows()) AddLog("warn", "Running outside Windows — tunnel core disabled");
        AddLog("info", IsPreview ? "Preview mode: offline sample data" : $"Server directory: {Directory.Countries.Count} countries");
    }

    public void AddLog(string level, string message)
    {
        var entry = new LogEntry { Time = DateTime.Now.ToString("HH:mm:ss"), Level = level, Message = message };
        lock (Logs) { Logs.Add(entry); if (Logs.Count > 600) Logs.RemoveAt(0); }
        LogAdded?.Invoke(entry);
    }

    public void RefreshRows()
    {
        var rows = Directory.Rows();
        foreach (var r in rows)
            if (Pings.TryGetValue(r.CountryCode + "|", out var p) && p.Length > 0) r.Ping = p;
        Servers = rows;
        Changed?.Invoke();
    }

    public async Task<bool> RefreshServersAsync()
    {
        if (IsPreview) { AddLog("info", "Demo directory: sample data only"); RefreshRows(); return false; }
        AddLog("info", "Refreshing the server directory…");
        var ok = await Directory.RefreshAsync(Store.Settings.UserAgent);
        AddLog(ok ? "info" : "warn", ok
            ? $"Server directory updated ({Directory.Countries.Count} countries)"
            : "Refresh failed: " + Directory.LastError);
        RefreshRows();
        return ok;
    }

    public async Task MeasureLatencyAsync()
    {
        AddLog("info", "Measuring latency…");
        var rows = Servers.Where(r => !r.IsCity && !r.IsAuto).ToArray();
        using var limit = new SemaphoreSlim(12);
        var measurements = await Task.WhenAll(rows.Select(async row =>
        {
            await limit.WaitAsync().ConfigureAwait(false);
            try
            {
                if (IsPreview) return (row.CountryCode, ms: (long)Random.Shared.Next(18, 140));
                var country = Directory.Countries.FirstOrDefault(c => c.Code == row.CountryCode);
                var server = country?.Cities.SelectMany(c => c.Servers).FirstOrDefault(x => !x.Quarantined && ServerDirectory.ConnectTarget(x).ok);
                var target = server is null ? ("", 0, false) : ServerDirectory.ConnectTarget(server);
                return (row.CountryCode, ms: target.Item3 ? await Latency.TcpAsync(target.Item1, target.Item2).ConfigureAwait(false) : -1);
            }
            finally { limit.Release(); }
        })).ConfigureAwait(false);
        foreach (var (country, ms) in measurements)
            Pings[country + "|"] = ms >= 0 ? ms + " ms" : "unreachable";
        AddLog("info", "Latency updated");
        RefreshRows();
    }

    public async Task ConnectAsync()
    {
        if (State is ConnState.Connected or ConnState.Connecting) { Disconnect(); return; }
        // A failed renewal can leave the old local proxy alive to avoid silently routing around it.
        if (State == ConnState.Error) Disconnect();
        if (Store.Auth.AccessToken.Length == 0 && !IsPreview)
        { Notice = "Sign in to your Firefox Account to connect."; Changed?.Invoke(); return; }
        if (!IsPreview) Usage.StartSession();
        var generation = Interlocked.Increment(ref _generation);
        State = ConnState.Connecting; Notice = ""; LastError = ""; Changed?.Invoke();
        await _connectGate.WaitAsync();
        try
        {
            void CheckCancelled() { if (generation != Volatile.Read(ref _generation)) throw new OperationCanceledException(); }
            CheckCancelled();
            Candidate cand;
            ProxyPass? livePass = null;
            Settings? activeSettings = null;
            if (IsPreview)
            {
                cand = new Candidate { Host = "fra-1.edge.mozilla.net", Port = 443, CountryName = "Germany", CityName = "Frankfurt", CountryCode = "DEU" };
                await Task.Delay(900); CheckCancelled();
            }
            else
            {
                if (SettingsValidation.HasSystemProxyAuthConflict(Store.Settings)) throw new Exception("System proxy cannot be used with local proxy authentication.");
                if (SettingsValidation.IncompleteProxyAuth(Store.Settings)) throw new Exception("Both local proxy user and password are required.");
                if (OperatingSystem.IsWindows() && Store.Settings.TunEnabled && !new System.Security.Principal.WindowsPrincipal(System.Security.Principal.WindowsIdentity.GetCurrent()).IsInRole(System.Security.Principal.WindowsBuiltInRole.Administrator))
                    throw new Exception("TUN requires administrator rights. Restart Foxify as administrator.");
                if (Directory.Countries.Count == 0 && !await RefreshServersAsync()) throw new Exception("Unable to load Mozilla server directory.");
                CheckCancelled();
                var candidates = await Directory.PickCandidatesAsync(SelectedCountry, SelectedCity); CheckCancelled();
                livePass = await Guardian.FetchProxyPassAsync(); CheckCancelled();
                activeSettings = Store.Settings.Clone();
                if (activeSettings.BlockQuic443) AddLog("warn", "UDP 443 blocking enabled for troubleshooting; some apps may not work. No direct fallback is added.");
                Volatile.Write(ref _startingEdges, generation);
                try
                {
                    var outcome = await EdgeFallback.TryAsync(candidates, activeSettings.TryAlternateEdges, async edge =>
                    {
                        CheckCancelled();
                        Usage.StartCounterSource();
                        var started = await Core.StartAsync(activeSettings, edge, livePass.Token); CheckCancelled();
                        if (!started) return null;
                        var ip = await ExitIpService.ProbeAsync(activeSettings.MixedPort, true, activeSettings.LocalProxyUser, activeSettings.LocalProxyPassword);
                        CheckCancelled();
                        if (ip != "Check failed" && Core.IsRunning) return ip;
                        Core.Stop();
                        return null;
                    }, CheckCancelled, (edge, attempt) => AddLog("warn", $"Edge attempt {attempt} did not verify ({edge.CountryCode}); trying the next eligible candidate when available."));
                    cand = outcome.Candidate; ExitIp = outcome.Result;
                }
                finally { Interlocked.CompareExchange(ref _startingEdges, 0, generation); }
                if (!Core.IsRunning) throw new Exception("Tunnel engine stopped during verification.");
                if (activeSettings.SetSystemProxy) _proxyLease!.Acquire(activeSettings.MixedPort);
                CheckCancelled();
            }
            Current = cand; State = ConnState.Connected;
            AddLog(IsPreview ? "info" : "success", IsPreview ? "Preview connection only — no proxy request was verified" : $"Proxy request verified via {cand.CountryName} · {cand.CityName}");
            if (IsPreview) StartPreviewTraffic();
            else StartPassRenewal(livePass!, cand, activeSettings!, generation);
            Changed?.Invoke();
        }
        catch (Exception ex)
        {
            if (!IsPreview) { try { _proxyLease?.Restore(); } catch (Exception e) { AddLog("error", "Proxy restore failed: " + e.Message); } Core.Stop(); Usage.Flush(); }
            if (generation == Volatile.Read(ref _generation))
            { LastError = ex.Message; Notice = ex.Message; State = ConnState.Error; AddLog("error", "Connection failed: " + ex.Message); Changed?.Invoke(); }
        }
        finally { _connectGate.Release(); }
    }

    private void CancelPassRenewal()
    {
        lock (_renewalLock)
        {
            _renewalCancellation?.Cancel();
            _renewalCancellation = null;
            _renewalSignal = null;
        }
    }

    private void SignalPassRejected()
    {
        lock (_renewalLock)
        {
            if (State != ConnState.Connected || _renewalSignal is null) return;
            try { if (_renewalSignal.CurrentCount == 0) _renewalSignal.Release(); }
            catch (ObjectDisposedException) { }
        }
    }

    private void StartPassRenewal(ProxyPass pass, Candidate candidate, Settings settings, int generation)
    {
        CancelPassRenewal();
        var cancellation = new CancellationTokenSource();
        var signal = new SemaphoreSlim(0, 1);
        lock (_renewalLock) { _renewalCancellation = cancellation; _renewalSignal = signal; }
        _ = RenewPassLoopAsync(pass, candidate, settings, generation, cancellation, signal);
    }

    private async Task RenewPassLoopAsync(ProxyPass pass, Candidate candidate, Settings settings, int generation,
        CancellationTokenSource cancellation, SemaphoreSlim signal)
    {
        var ct = cancellation.Token;
        bool CurrentGeneration() => !ct.IsCancellationRequested && generation == Volatile.Read(ref _generation);
        var rejectionRetries = 0;
        try
        {
            while (CurrentGeneration())
            {
                var wait = PassRenewalPolicy.UntilRenewal(pass.ExpiresAt, DateTimeOffset.UtcNow, false);
                bool rejected;
                rejected = await signal.WaitAsync(wait, ct);
                if (!CurrentGeneration()) return;
                rejectionRetries = rejected ? rejectionRetries + 1 : 0;
                if (rejectionRetries > 1) await Task.Delay(PassRenewalRecovery.RetryDelay(rejectionRetries - 1, new Exception()), ct);
                if (!CurrentGeneration()) return;
                try
                {
                    pass = await PassRenewalRecovery.RunAsync(
                        async token => {
                            token.ThrowIfCancellationRequested(); AddLog("info", "Renewing the proxy pass…");
                            var next = await Guardian.FetchProxyPassAsync(); token.ThrowIfCancellationRequested();
                            if (next.ExpiresAt > 0 && next.ExpiresAt <= DateTimeOffset.UtcNow.ToUnixTimeSeconds() + 5) throw new Exception("The renewed pass is already expired.");
                            return next;
                        },
                        async (next, token) => {
                            await _connectGate.WaitAsync(token);
                            try {
                                if (!CurrentGeneration()) throw new OperationCanceledException(token);
                                // Discard old-core rejections before changing the pass; new ones
                                // emitted after rotation remain queued for the next loop.
                                while (signal.Wait(0)) { }
                                await Core.RotatePassAsync(next.Token, token);
                                if (!CurrentGeneration()) throw new OperationCanceledException(token);
                                if (rejected)
                                {
                                    var ip = await ExitIpService.ProbeAsync(settings.MixedPort, true, settings.LocalProxyUser, settings.LocalProxyPassword);
                                    if (!CurrentGeneration()) throw new OperationCanceledException(token);
                                    if (ip == "Check failed" || !Core.IsRunning) throw new Exception("Renewed proxy could not be verified.");
                                    ExitIp = ip;
                                }
                                if (!Core.IsRunning) throw new Exception("Tunnel core stopped during renewal.");
                                State = ConnState.Connected; Notice = ""; LastError = "";
                                AddLog("success", "Proxy pass renewed without restarting the tunnel core."); Changed?.Invoke();
                            } finally { _connectGate.Release(); }
                        },
                        (error, attempt, delay) => {
                            if (!CurrentGeneration()) return;
                            State = ConnState.Connecting; Notice = "Connection interrupted; retrying proxy renewal"; LastError = "";
                            AddLog("warn", $"Proxy renewal attempt {attempt} failed: {PassRenewalRecovery.SafeReason(error)} Retrying in {delay.TotalSeconds:0} seconds."); Changed?.Invoke();
                        }, null, ct);
                }
                catch (Exception ex) when (PassRenewalRecovery.IsPermanent(ex) && CurrentGeneration())
                {
                    Core.Stop(); LastError = PassRenewalRecovery.SafeReason(ex) + " Disconnect to restore the previous system proxy.";
                    Notice = ""; State = ConnState.Error; AddLog("error", LastError); Changed?.Invoke(); return;
                }
            }
        }
        catch (OperationCanceledException) { }
        finally
        {
            lock (_renewalLock)
            {
                if (ReferenceEquals(_renewalCancellation, cancellation)) { _renewalCancellation = null; _renewalSignal = null; }
            }
            signal.Dispose(); cancellation.Dispose();
        }
    }

    private void StartPreviewTraffic()
    {
        _previewSeconds = 0;
        _previewTimer?.Dispose();
        _previewTimer = new Timer(_ =>
        {
            _previewSeconds++;
            Traffic = new TrafficSnapshot
            {
                RxRate = _rnd.Next(180_000, 2_400_000),
                TxRate = _rnd.Next(40_000, 480_000),
                ConnectedSeconds = _previewSeconds
            };
            Changed?.Invoke();
        }, null, 1000, 1000);
    }

    // Invalidate in-flight work without touching the core while StartAsync owns it.
    public void CancelConnection()
    {
        Interlocked.Increment(ref _generation);
        CancelPassRenewal();
    }

    public async Task DisconnectSafelyAsync()
    {
        CancelConnection();
        await _connectGate.WaitAsync().ConfigureAwait(false);
        try { Disconnect(); }
        finally { _connectGate.Release(); }
    }

    public void Disconnect()
    {
        CancelConnection();
        _previewTimer?.Dispose();
        _previewTimer = null;
        Core.Stop();
        if (!IsPreview) Usage.Flush();
        if (!IsPreview && OperatingSystem.IsWindows()) { try { _proxyLease?.Restore(); } catch (Exception ex) { AddLog("error", "Proxy restore failed: " + ex.Message); } }
        State = ConnState.Disconnected;
        Current = null;
        Traffic = new TrafficSnapshot();
        Notice = ""; LastError = ""; ExitIp = "";
        AddLog("disconnect", "Disconnected");
        Changed?.Invoke();
    }

    public async Task<string?> SignInAsync(string email, string password)
    {
        if (IsPreview) return "Sign-in is disabled in the demo; do not enter real credentials.";
        try
        {
            await Fxa.LoginAsync(email, password);
            await AfterSignInAsync();
            return null;
        }
        catch (VerificationRequiredException ex)
        {
            VerificationMethod = ex.Method;
            Changed?.Invoke();
            return ex.Message;
        }
        catch (Exception ex) { return ex.Message; }
    }

    public async Task<string?> VerifyAsync(string code)
    {
        if (IsPreview) return "Verification disabled in preview.";
        try
        {
            if (VerificationMethod == "totp") await Fxa.VerifyTotpCodeAsync(code);
            else await Fxa.VerifyEmailCodeAsync(code);
            await AfterSignInAsync();
            return null;
        }
        catch (Exception ex) { return ex.Message; }
    }

    private async Task AfterSignInAsync()
    {
        var auth = Store.Auth;
        try
        {
            var ent = await Guardian.EntitlementAsync();
            auth.Unlimited = !ent.LimitedBandwidth && !ent.HasQuota;
            auth.QuotaMax = ent.MaxBytes;
            auth.QuotaLeft = ent.QuotaRemaining;
        }
        catch { }
        Store.SaveAuth(auth);
        AddLog("success", "Signed in as " + auth.Email);
        _ = RefreshServersAsync();
    }

    public void Logout()
    {
        Disconnect();
        Fxa.Logout();
        AddLog("info", "Signed out");
        Changed?.Invoke();
    }

    public void SaveSettings(Settings s)
    {
        Store.SaveSettings(s);
        AddLog("info", "Settings saved");
        Changed?.Invoke();
    }

    public async Task CheckExitIpAsync()
    {
        if (State != ConnState.Connected) { AddLog("warn", "Connect first before checking the exit IP."); return; }
        var generation = Volatile.Read(ref _generation);
        ExitIp = "Checking…";
        Changed?.Invoke();
        var result = IsPreview ? "Demo only" : await ExitIpService.ProbeAsync(Store.Settings.MixedPort, true, Store.Settings.LocalProxyUser, Store.Settings.LocalProxyPassword);
        if (generation != Volatile.Read(ref _generation) || State != ConnState.Connected) return;
        ExitIp = result;
        AddLog("info", "Exit IP: " + ExitIp);
        Changed?.Invoke();
    }

    public async Task RunDiagnosticsAsync()
    {
        if (IsPreview) { AddLog("warn", "Diagnostics disabled in demo mode."); return; }
        await Diagnostics.RunAsync(Store.Settings, Store.Auth.AccessToken.Length > 0, Directory, State == ConnState.Connected,
            (level, message) => { AddLog(level, message); return Task.CompletedTask; });
    }
}
