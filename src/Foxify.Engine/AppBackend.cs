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

using System;
using System.Collections.Generic;
using System.Collections.Concurrent;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;

namespace Foxify.Engine;

/// <summary>Process-wide backend: settings, account, Guardian, server list, tunnel.</summary>
public sealed class AppBackend : IDisposable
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
    private readonly ConnectivityMonitor _network;
    private int _autoReconnectAttempts;
    private int _userRequested;          // 1 while the user wants to stay connected
    private int _repairing;
    public DateTimeOffset? ConnectedSince { get; private set; }
    public bool KillSwitchActive { get; private set; }
    public string KillSwitchError { get; private set; } = "";
    public bool NetworkUp { get; private set; } = true;
    public int AutoReconnectAttempt { get; private set; }

    public AppBackend()
    {
        Store = new Store();
        Usage = new UsageTracker(Store.DataDir);
        Fxa = new FirefoxAccounts(Store);
        Guardian = new Guardian(Fxa);
        Directory = new ServerDirectory(Store.DataDir);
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
        _network = new ConnectivityMonitor(message => AddLog("info", message));
        _network.WentOffline += OnNetworkLost;
        _network.CameOnline += OnNetworkBack;
        _network.NetworkChanged += _signature =>
        {
            Changed?.Invoke();
            // A different network usually needs a fresh proxy lease; re-dial quietly.
            if (State == ConnState.Connected && Store.Settings.AutoReconnect) _ = Task.Run(() => ReconnectAsync("The network changed."));
        };
        if (OperatingSystem.IsWindows() && KillSwitch.WasActiveOnLastRun)
        {
            KillSwitch.Restore();
            AddLog("warn", "Removed kill-switch firewall rules left over from a previous session.");
        }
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
                if (Store.Settings.AutoReconnect && Volatile.Read(ref _userRequested) == 1)
                    _ = Task.Run(() => ReconnectAsync(reason));
                else
                    DisableKillSwitch("the tunnel stopped");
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
        var now = DateTime.Now;
        var entry = new LogEntry
        {
            Time = now.ToString("HH:mm:ss"), Timestamp = now.ToString("yyyy-MM-dd HH:mm:ss"),
            Level = level, Message = message
        };
        lock (Logs) { Logs.Add(entry); if (Logs.Count > 600) Logs.RemoveAt(0); }
        LogAdded?.Invoke(entry);
    }

    /// <summary>
    /// The whole engine log as one text block, with the environment at the top.
    ///
    /// The log panel only ever shows the last few hundred lines and they are gone when the
    /// app closes; this is the version that can be kept, opened in a text editor, or sent
    /// with a bug report. No credentials are in it — the proxy pass travels in the core's
    /// own configuration document, which is never logged.
    /// </summary>
    public string DumpLog()
    {
        var text = new System.Text.StringBuilder();
        text.AppendLine("# Foxify log");
        text.AppendLine($"# {DateTime.Now:yyyy-MM-dd HH:mm:ss zzz}");
        text.AppendLine($"# elevated: {IsElevated}  state: {State}  tunnel: {Store.Settings.TunEnabled}  " +
            $"system proxy: {Store.Settings.SetSystemProxy}  mixed port: {Store.Settings.MixedPort}");
        text.AppendLine($"# os: {Environment.OSVersion} ({Environment.Version})  arch: {System.Runtime.InteropServices.RuntimeInformation.ProcessArchitecture}");
        text.AppendLine($"# edge: {ExitIp}");
        text.AppendLine();
        lock (Logs)
        {
            foreach (var entry in Logs)
                text.AppendLine($"{(entry.Timestamp.Length > 0 ? entry.Timestamp : entry.Time)}  {entry.Level.ToUpperInvariant().PadRight(5)} {entry.Message}");
        }
        return text.ToString();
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
        Interlocked.Exchange(ref _userRequested, 1);
        Volatile.Write(ref _autoReconnectAttempts, 0);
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
                if (activeSettings.TunEnabled && Foxify.Engine.CoreConfig.UsesFallbackDoh(activeSettings))
                    AddLog("info", "Full tunnel needs a resolvable DoH server; the selected DNS option has none, so Google DoH is used through the tunnel for this session.");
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
            Current = cand; State = ConnState.Connected; ConnectedSince = DateTimeOffset.UtcNow;
            Volatile.Write(ref _autoReconnectAttempts, 0); AutoReconnectAttempt = 0;
            if (Store.Settings.KillSwitch && !IsPreview) EnableKillSwitch(activeSettings!);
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
        Interlocked.Exchange(ref _userRequested, 0);
        CancelConnection();
        _previewTimer?.Dispose();
        _previewTimer = null;
        Core.Stop();
        if (!IsPreview) Usage.Flush();
        if (!IsPreview && OperatingSystem.IsWindows()) { try { _proxyLease?.Restore(); } catch (Exception ex) { AddLog("error", "Proxy restore failed: " + ex.Message); } }
        DisableKillSwitch("disconnected");
        State = ConnState.Disconnected;
        Current = null;
        ConnectedSince = null;
        Traffic = new TrafficSnapshot();
        Notice = ""; LastError = ""; ExitIp = "";
        AddLog("disconnect", "Disconnected");
        Changed?.Invoke();
    }


    // ---------------------------------------------------------------- network watch

    private void OnNetworkLost()
    {
        NetworkUp = false;
        Changed?.Invoke();
        if (State != ConnState.Connected) return;
        AddLog("warn", Store.Settings.KillSwitch
            ? "Offline. The kill switch keeps blocking traffic while Foxify waits for the network."
            : "Offline. The tunnel can no longer reach the edge.");
    }

    private void OnNetworkBack()
    {
        NetworkUp = true;
        Changed?.Invoke();
        if (Volatile.Read(ref _userRequested) == 1 && Store.Settings.AutoReconnect
            && State is ConnState.Connected or ConnState.Error)
            _ = Task.Run(() => ReconnectAsync("The network is back."));
    }

    /// <summary>Tears the tunnel down and dials again, keeping the kill switch installed meanwhile.</summary>
    public async Task ReconnectAsync(string reason, bool userInitiated = false)
    {
        if (IsPreview) return;
        if (userInitiated) Interlocked.Exchange(ref _userRequested, 1);
        if (Volatile.Read(ref _userRequested) != 1) return;

        var attempt = Interlocked.Increment(ref _autoReconnectAttempts);
        AutoReconnectAttempt = attempt;
        var delay = TimeSpan.FromSeconds(Math.Min(30, Math.Pow(2, Math.Min(4, attempt - 1))));
        AddLog("warn", $"Reconnecting in {delay.TotalSeconds:0}s ({reason}) attempt {attempt}.");
        State = ConnState.Connecting;
        Notice = "Reconnecting…";
        Changed?.Invoke();

        try { await Task.Delay(delay).ConfigureAwait(false); }
        catch { }

        if (Volatile.Read(ref _userRequested) != 1) return;

        // Never drop the kill switch during this window: keeping it installed is the
        // whole point of reconnecting silently.
        CancelConnection();
        await _connectGate.WaitAsync().ConfigureAwait(false);
        try
        {
            Core.Stop();
            try { _proxyLease?.Restore(); } catch { }
        }
        finally { _connectGate.Release(); }

        if (Volatile.Read(ref _userRequested) != 1) return;
        await ConnectAsync().ConfigureAwait(false);
    }

    /// <summary>Single entry point for the tray menu and tray double-click.</summary>
    public async Task ToggleFromTrayAsync()
    {
        if (State is ConnState.Connected or ConnState.Connecting) await DisconnectSafelyAsync().ConfigureAwait(false);
        else if (State == ConnState.Error) await ReconnectAsync("manual retry", userInitiated: true).ConfigureAwait(false);
        else await ConnectAsync().ConfigureAwait(false);
    }

    // ---------------------------------------------------------------- kill switch

    private void EnableKillSwitch(Settings settings)
    {
        if (!OperatingSystem.IsWindows()) return;
        if (!KillSwitch.IsElevated)
        {
            KillSwitchError = "The kill switch needs administrator rights. Restart Foxify as administrator.";
            KillSwitchActive = false;
            AddLog("warn", KillSwitchError);
            Changed?.Invoke();
            return;
        }
        var error = KillSwitch.Enable(settings.MixedPort, settings.BypassLocalNetwork, settings.TunEnabled, Core.CorePath);
        KillSwitchActive = error is null;
        KillSwitchError = error ?? "";
        if (error is null)
            AddLog("success", settings.TunEnabled
                ? "Kill switch armed: only the tunnel, the tunnel core, the local proxy and DHCP can leave this device."
                : "Kill switch armed: only the tunnel core, the local proxy, DHCP and LAN can leave this device.");
        else
            AddLog("error", "Kill switch could not be armed: " + error);
        Changed?.Invoke();
    }

    private void DisableKillSwitch(string why)
    {
        if (!OperatingSystem.IsWindows()) return;
        var was = KillSwitchActive || KillSwitch.IsActive;
        KillSwitch.Remove();
        KillSwitchActive = false;
        KillSwitchError = "";
        if (was) AddLog("info", "Kill switch released (" + why + ").");
    }

    /// <summary>Removes firewall rules and restores the previous system proxy.</summary>
    public void RepairNetwork()
    {
        if (Interlocked.Exchange(ref _repairing, 1) == 1) return;
        try
        {
            AddLog("info", "Repairing network settings…");
            DisableKillSwitch("manual repair");
            try { _proxyLease?.Restore(); } catch (Exception ex) { AddLog("error", "Proxy restore failed: " + ex.Message); }
            SystemProxy.Clear();
            if (OperatingSystem.IsWindows())
            {
                // Reset the WinHTTP proxy too; some apps only read that one.
                try
                {
                    var psi = new System.Diagnostics.ProcessStartInfo("netsh", "winhttp reset proxy")
                    { UseShellExecute = false, CreateNoWindow = true };
                    using var process = System.Diagnostics.Process.Start(psi);
                    process?.WaitForExit(5000);
                }
                catch { }
            }
            AddLog("success", "Network settings are back to the Windows default.");
            Changed?.Invoke();
        }
        finally { Interlocked.Exchange(ref _repairing, 0); }
    }

    public void Dispose()
    {
        try { _network.Dispose(); } catch { }
        DisableKillSwitch("exit");
        try { _previewTimer?.Dispose(); } catch { }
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
        // The control-plane client caches its HttpClient; drop it so a changed upstream
        // proxy is picked up on the very next Guardian or Firefox Accounts request.
        Fxa.ReloadProxy();
        if (!string.IsNullOrWhiteSpace(s.UpstreamProxy))
            AddLog("info", "Control plane will use the upstream proxy " + s.UpstreamProxy.Trim());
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

    public bool IsElevated => KillSwitch.IsElevated;

    /// <summary>
    /// Switches the client between "proxy on this machine" and "every application in the
    /// tunnel", and says what that means.
    ///
    /// TUN mode is the one the user actually asked for: it is not a proxy setting, it is a
    /// routing table, so a program that ignores the Windows proxy — a game, a terminal, an
    /// installer — is covered too. It needs elevation, which is a Windows rule and not
    /// something the app can talk its way out of, and an unelevated process cannot simply
    /// promote itself. So when the mode cannot be armed the reason is logged in full and
    /// the settings are left exactly as they were; nothing is saved that would not work on
    /// the next launch.
    /// </summary>
    public bool TrySetTunnelMode(bool enabled)
    {
        if (!OperatingSystem.IsWindows())
        {
            AddLog("warn", "Full-tunnel mode is a Windows feature; this build keeps to the local proxy.");
            return false;
        }
        if (enabled && !KillSwitch.IsElevated)
        {
            AddLog("error", "Full-tunnel mode needs administrator rights. Close Foxify and start it " +
                "as administrator (right-click the shortcut, then Run as administrator); the mode " +
                "will arm itself and every application is routed through the tunnel.");
            return false;
        }

        var settings = Store.Settings.Clone();
        settings.TunEnabled = enabled;
        // A TUN carries the machine by itself; pointing WinINET at the proxy as well would
        // route the proxy's own traffic into the tunnel twice.
        settings.SetSystemProxy = !enabled;
        SaveSettings(settings);
        AddLog("info", enabled
            ? "Full-tunnel mode armed: every application is routed through the adapter. The local " +
              "proxy stays available on port " + settings.MixedPort + " for split browsing."
            : "Full-tunnel mode off: back to the system proxy on port " + settings.MixedPort + ".");
        return true;
    }

    /// <summary>
    /// Restarts Foxify elevated, so full-tunnel mode can be turned on without the user
    /// hunting for the executable.
    /// </summary>
    /// <returns>true when the elevated copy was started and this process should exit.</returns>
    public bool RelaunchElevated()
    {
        if (!OperatingSystem.IsWindows()) return false;
        try
        {
            var path = Environment.ProcessPath;
            if (string.IsNullOrEmpty(path)) { AddLog("error", "Cannot find this executable to restart it."); return false; }
            var start = new System.Diagnostics.ProcessStartInfo(path)
            {
                UseShellExecute = true,
                Verb = "runas",
                WorkingDirectory = AppContext.BaseDirectory
            };
            System.Diagnostics.Process.Start(start);
            AddLog("info", "Restarting with administrator rights; answer Yes to the Windows prompt.");
            return true;
        }
        catch (Exception ex)
        {
            // A declined UAC prompt lands here, and that is a decision, not a bug.
            AddLog("warn", "The restart was declined or failed: " + ex.Message);
            return false;
        }
    }

    public async Task RunDiagnosticsAsync()
    {
        if (IsPreview) { AddLog("warn", "Diagnostics disabled in demo mode."); return; }
        await Diagnostics.RunAsync(Store.Settings, Store.Auth.AccessToken.Length > 0, Directory, State == ConnState.Connected,
            (level, message) => { AddLog(level, message); return Task.CompletedTask; });
    }
}
