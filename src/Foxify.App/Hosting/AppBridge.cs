using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Avalonia.Controls;
using Avalonia.Threading;
using Foxify.Engine;

namespace Foxify.UI.Hosting;

/// <summary>
/// The bridge between the web UI and the desktop engine. Every call from the
/// page is a single JSON envelope; replies come back as a serialised result.
/// State is pushed to the page on the "foxify:event" channel.
/// </summary>
internal sealed class AppBridge : IDisposable
{
    private readonly AppBackend _backend;
    private readonly Window _window;
    private readonly Action _shutdown;
    private readonly Action<string> _send;
    private readonly Action _dragRequested;
    private readonly SemaphoreSlim _gate = new(1, 1);
    private readonly object _logLock = new();
    private readonly List<LogEntry> _log = new();

    public AppBridge(AppBackend backend, Window window, Action<string> send, Action shutdown, Action dragRequested)
    {
        _backend = backend;
        _window = window;
        _send = send;
        _shutdown = shutdown;
        _dragRequested = dragRequested;
        _backend.LogAdded += OnLog;
        _backend.Changed += OnChanged;
    }

    private void OnLog(LogEntry entry)
    {
        lock (_logLock)
        {
            _log.Add(entry);
            if (_log.Count > 600) _log.RemoveRange(0, _log.Count - 600);
        }
        Push("log", entry);
    }

    private void OnChanged()
    {
        // The engine raises Changed very often (traffic ticks). The page only needs
        // the derived values it cannot compute itself.
        Push("traffic", Traffic());
    }

    public void Push(string channel, object payload)
    {
        var node = new JsonObject
        {
            ["channel"] = channel,
            ["payload"] = JsonSerializer.SerializeToNode(payload)
        };
        var json = node.ToJsonString();
        Dispatcher.UIThread.Post(() => _send(json));
    }

    private object Traffic()
    {
        var t = _backend.Traffic;
        return new
        {
            rx = t.RxRate,
            tx = t.TxRate,
            seconds = t.ConnectedSeconds,
            totalDown = t.TotalDownload,
            totalUp = t.TotalUpload
        };
    }

    private object Conn()
    {
        var s = _backend.Store.Settings;
        return new
        {
            state = _backend.State.ToString().ToLowerInvariant(),
            notice = _backend.Notice,
            error = _backend.LastError,
            exitIp = _backend.ExitIp,
            location = _backend.Current is null ? "" : (_backend.Current.CountryName + " · " + _backend.Current.CityName).Trim(' ', '·')
        };
    }

    private object Usage()
    {
        var p = _backend.Usage.Periods();
        var days = new List<object>();
        var today = DateTime.Now.Date;
        // Rendering the last 14 local days from the engine's day buckets.
        for (var i = 13; i >= 0; i--)
        {
            var day = today.AddDays(-i);
            days.Add(new { label = day.ToString("dd"), bytes = _backend.Usage.BytesOn(day) });
        }
        return new
        {
            today = p.Today,
            week = p.Week,
            month = p.Month,
            total = _backend.Usage.TotalBytes,
            since = p.TrackingSince.ToString("yyyy-MM-dd"),
            days
        };
    }

    private object Account()
    {
        var a = _backend.Store.Auth;
        return new
        {
            signedIn = a.Email.Length > 0 && a.AccessToken.Length > 0,
            email = a.Email,
            unlimited = a.Unlimited,
            quotaLeft = a.QuotaLeft,
            quotaMax = a.QuotaMax,
            verify = _verification
        };
    }

    private string _verification = "";

    private object SettingsDto()
    {
        var s = _backend.Store.Settings;
        return new
        {
            tun = s.TunEnabled,
            systemProxy = s.SetSystemProxy,
            mixedPort = s.MixedPort,
            dnsProvider = s.DnsProvider,
            customDoh = s.CustomDoh,
            ipMode = s.IpMode,
            mtu = s.Mtu,
            bypassLocalNetwork = s.BypassLocalNetwork,
            connectOnLaunch = s.ConnectOnLaunch,
            tryAlternateEdges = s.TryAlternateEdges,
            fragmentOnDpi = s.FragmentOnDpi,
            blockQuic443 = s.BlockQuic443,
            userAgent = s.UserAgent
        };
    }

    private sealed record ServerItem(string code, string name, string sub, string ping, bool auto, string flag);
    private sealed record SelectedItem(string code, string name, string sub, string flag);
    private sealed record ServersPayload(List<ServerItem> servers, SelectedItem? selected, List<string> favorites);

    private ServersPayload ServersDto()
    {
        var rows = _backend.Servers
            .Select(r => new ServerItem(r.CountryCode, r.Name, r.Sub, r.Ping, r.IsAuto, FlagLookup.Code(r.CountryCode) ?? ""))
            .ToList();

        SelectedItem? selected = null;
        if (_backend.Current is { } c)
        {
            selected = new SelectedItem(c.CountryCode, c.CountryName, c.CityName, FlagLookup.Code(c.CountryCode) ?? "");
        }
        else
        {
            var row = _backend.Servers.FirstOrDefault(r => r.CountryCode == _backend.SelectedCountry);
            if (row is not null) selected = new SelectedItem(row.CountryCode, row.IsAuto ? "Fastest available" : row.Name, row.Sub, FlagLookup.Code(row.CountryCode) ?? "");
        }

        var favorites = _backend.Store.Settings.FavoriteCountries
            .Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .ToList();

        return new ServersPayload(rows, selected, favorites);
    }

    public async Task<string> HandleAsync(string payload)
    {
        JsonNode? node;
        try { node = JsonNode.Parse(payload); }
        catch { return "null"; }
        if (node is not JsonObject root) return "null";

        var action = root["action"]?.GetValue<string>() ?? "";
        var args = root["payload"] as JsonObject ?? new JsonObject();

        try
        {
            await _gate.WaitAsync().ConfigureAwait(false);
            try
            {
                var result = await DispatchAsync(action, args).ConfigureAwait(false);
                return JsonSerializer.Serialize(result);
            }
            finally { _gate.Release(); }
        }
        catch (Exception ex)
        {
            return JsonSerializer.Serialize(new { error = ex.Message });
        }
    }

    private async Task<object?> DispatchAsync(string action, JsonObject args)
    {
        switch (action)
        {
            case "app.state":
            {
                var servers = ServersDto();
                return new
                {
                    settings = SettingsDto(),
                    conn = Conn(),
                    traffic = Traffic(),
                    usage = Usage(),
                    servers = servers.servers,
                    selected = servers.selected,
                    favorites = servers.favorites,
                    directory = new { countries = _backend.Directory.Countries.Count, refreshedAt = "" },
                    account = Account(),
                    logs = Snapshot()
                };
            }

            case "window.minimize":
                Dispatcher.UIThread.Post(() => _window.WindowState = WindowState.Minimized);
                return new { ok = true };

            case "window.maximize":
                Dispatcher.UIThread.Post(() =>
                    _window.WindowState = _window.WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized);
                return new { ok = true };

            case "window.close":
                Dispatcher.UIThread.Post(() => _window.Hide());
                return new { ok = true };

            case "window.dragStart":
                Dispatcher.UIThread.Post(_dragRequested);
                return new { ok = true };

            case "connection.connect":
                _ = Task.Run(async () =>
                {
                    await _backend.ConnectAsync().ConfigureAwait(false);
                    Push("conn", Conn());
                    Push("servers", ServersDto());
                });
                _verification = "";
                Push("conn", Conn());
                return new { ok = true };

            case "connection.disconnect":
                _ = Task.Run(async () =>
                {
                    await _backend.DisconnectSafelyAsync().ConfigureAwait(false);
                    Push("conn", Conn());
                });
                Push("conn", Conn());
                return new { ok = true };

            case "connection.exitIp":
                await _backend.CheckExitIpAsync().ConfigureAwait(false);
                Push("conn", Conn());
                return _backend.ExitIp;

            case "directory.refresh":
                var ok = await _backend.RefreshServersAsync().ConfigureAwait(false);
                Push("servers", ServersDto());
                return ok;

            case "directory.latency":
                _ = Task.Run(async () =>
                {
                    await _backend.MeasureLatencyAsync().ConfigureAwait(false);
                    Push("servers", ServersDto());
                });
                return new { ok = true };

            case "location.select":
            {
                var code = args["code"]?.GetValue<string>() ?? "REC";
                var sub = args["sub"]?.GetValue<string>() ?? "";
                var settings = _backend.Store.Settings.Clone();
                settings.CountryCode = code;
                settings.CityCode = sub;
                _backend.Store.SaveSettings(settings);
                _backend.SelectedCountry = code;
                _backend.SelectedCity = sub;
                _backend.RefreshRows();
                Push("servers", ServersDto());
                return new { ok = true };
            }

            case "location.favorite":
            {
                var code = args["code"]?.GetValue<string>() ?? "";
                var on = args["on"]?.GetValue<bool>() ?? false;
                var favorites = _backend.Store.Settings.FavoriteCountries
                    .Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
                    .ToHashSet(StringComparer.OrdinalIgnoreCase);
                if (on) favorites.Add(code); else favorites.Remove(code);
                var settings = _backend.Store.Settings.Clone();
                settings.FavoriteCountries = string.Join(',', favorites);
                _backend.Store.SaveSettings(settings);
                Push("servers", ServersDto());
                return new { ok = true };
            }

            case "settings.update":
            {
                var key = args["key"]?.GetValue<string>() ?? "";
                var value = args["value"];
                var settings = _backend.Store.Settings.Clone();
                switch (key)
                {
                    case "tun": settings.TunEnabled = value?.GetValue<bool>() ?? false; break;
                    case "systemProxy": settings.SetSystemProxy = value?.GetValue<bool>() ?? false; break;
                    case "mixedPort": settings.MixedPort = Math.Clamp(value?.GetValue<int>() ?? 1080, 1024, 65535); break;
                    case "dnsProvider": settings.DnsProvider = value?.GetValue<string>() ?? "google"; break;
                    case "customDoh": settings.CustomDoh = value?.GetValue<string>() ?? ""; break;
                    case "ipMode": settings.IpMode = value?.GetValue<string>() ?? "dual_stack"; break;
                    case "mtu": settings.Mtu = Math.Clamp(value?.GetValue<int>() ?? 1280, 576, 9000); break;
                    case "bypassLocalNetwork": settings.BypassLocalNetwork = value?.GetValue<bool>() ?? true; break;
                    case "connectOnLaunch": settings.ConnectOnLaunch = value?.GetValue<bool>() ?? false; break;
                    case "tryAlternateEdges": settings.TryAlternateEdges = value?.GetValue<bool>() ?? true; break;
                    case "fragmentOnDpi": settings.FragmentOnDpi = value?.GetValue<bool>() ?? false; break;
                    case "blockQuic443": settings.BlockQuic443 = value?.GetValue<bool>() ?? false; break;
                    case "userAgent": settings.UserAgent = value?.GetValue<string>() ?? settings.UserAgent; break;
                    default: return new { error = "Unknown setting: " + key };
                }
                if (settings.DnsProvider == "custom" && !SettingsValidation.ValidDoh(settings.CustomDoh))
                    return new { error = "Enter a valid https:// DoH URL (no query, user-info or fragment)." };
                _backend.Store.SaveSettings(settings);
                Push("settings", SettingsDto());
                return new { ok = true };
            }

            case "settings.reset":
            {
                var defaults = new Settings();
                defaults.CountryCode = _backend.Store.Settings.CountryCode;
                defaults.CityCode = _backend.Store.Settings.CityCode;
                defaults.FavoriteCountries = _backend.Store.Settings.FavoriteCountries;
                _backend.Store.SaveSettings(defaults);
                Push("settings", SettingsDto());
                return new { ok = true, settings = SettingsDto() };
            }

            case "account.login":
            {
                if (_backend.IsPreview) return new { error = "Sign-in is unavailable in preview mode." };
                var email = args["email"]?.GetValue<string>() ?? "";
                var password = args["password"]?.GetValue<string>() ?? "";
                var error = await _backend.SignInAsync(email, password).ConfigureAwait(false);
                if (error is null) { _verification = ""; Push("account", Account()); Push("servers", ServersDto()); return new { ok = true }; }
                _verification = _backend.VerificationMethod;
                Push("account", Account());
                return new { error };
            }

            case "account.verify":
            {
                var code = args["code"]?.GetValue<string>() ?? "";
                var error = await _backend.VerifyAsync(code).ConfigureAwait(false);
                if (error is null) { _verification = ""; Push("account", Account()); return new { ok = true }; }
                return new { error };
            }

            case "account.logout":
                _backend.Logout();
                _verification = "";
                Push("account", Account());
                return new { ok = true };

            case "log.copy":
            {
                var text = args["text"]?.GetValue<string>() ?? "";
                Dispatcher.UIThread.Post(async () =>
                {
                    try
                    {
                        if (_window.Clipboard is { } clipboard)
                            await Avalonia.Input.Platform.ClipboardExtensions.SetTextAsync(clipboard, text);
                    }
                    catch { }
                });
                return new { ok = true };
            }

            case "diagnostics.run":
                _ = Task.Run(() => _backend.RunDiagnosticsAsync());
                return new { ok = true };

            case "shell.open":
            {
                var target = args["target"]?.GetValue<string>() ?? "";
                var url = target == "repo" ? "https://github.com/fusagein/Foxify" : target;
                if (url.StartsWith("https://", StringComparison.Ordinal))
                    Process.Start(new ProcessStartInfo(url) { UseShellExecute = true });
                return new { ok = true };
            }

            case "app.quit":
                _shutdown();
                return new { ok = true };

            default:
                return new { error = "Unknown action: " + action };
        }
    }

    private List<LogEntry> Snapshot()
    {
        lock (_logLock) return _log.ToList();
    }

    public void Dispose()
    {
        _backend.LogAdded -= OnLog;
        _backend.Changed -= OnChanged;
    }
}
