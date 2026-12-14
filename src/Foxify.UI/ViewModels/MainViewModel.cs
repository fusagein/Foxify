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
using System.Collections.ObjectModel;
using System.Linq;
using System.Threading.Tasks;
using Avalonia.Threading;
using Foxify.Engine;
using Foxify.UI.Controls;

namespace Foxify.UI.ViewModels;

internal static class Iso3
{
    private static readonly System.Collections.Generic.Dictionary<string, string> Map = new(StringComparer.OrdinalIgnoreCase)
    {
        ["USA"] = "us", ["DEU"] = "de", ["NLD"] = "nl", ["FRA"] = "fr", ["GBR"] = "gb", ["JPN"] = "jp",
        ["CAN"] = "ca", ["SWE"] = "se", ["AUS"] = "au", ["CHE"] = "ch", ["AUT"] = "at", ["BEL"] = "be",
        ["DNK"] = "dk", ["FIN"] = "fi", ["NOR"] = "no", ["ESP"] = "es", ["ITA"] = "it", ["PRT"] = "pt",
        ["IRL"] = "ie", ["POL"] = "pl", ["CZE"] = "cz", ["ROU"] = "ro", ["SGP"] = "sg", ["HKG"] = "hk",
        ["IND"] = "in", ["BRA"] = "br", ["ZAF"] = "za", ["TUR"] = "tr", ["ARE"] = "ae", ["ISR"] = "il",
        ["KOR"] = "kr", ["TWN"] = "tw", ["MEX"] = "mx", ["ARG"] = "ar", ["NZL"] = "nz", ["GRC"] = "gr"
    };

    public static string ToIso2(string code) => Map.TryGetValue(code, out var iso2) ? iso2 : "";
}

public sealed class CountryTile : ViewModelBase
{
    public required string Code { get; init; }
    public required string Name { get; init; }
    public required string Sub { get; init; }
    public required string Group { get; init; }
    public required string Flag { get; init; }
    public bool IsAuto { get; init; }
    public bool IsCity { get; init; }
    public bool Favourite { get; init; }
    public string Ping { get; set; } = "";

    private bool _selected;
    public bool Selected { get => _selected; set => Set(ref _selected, value); }

    public bool HasFlag => Flag.Length > 0;
    public bool HasPing => Ping.Length > 0;
    public bool IsFast => Ping.EndsWith(" ms") && int.TryParse(Ping.Replace(" ms", ""), out var ms) && ms <= 80;
}

public sealed class LogRow
{
    public string Time { get; init; } = "";
    public string Level { get; init; } = "info";
    public string Message { get; init; } = "";
    public string LevelLabel => Level.ToUpperInvariant();
}

public sealed class MainViewModel : ViewModelBase
{
    private readonly AppBackend _engine;
    private readonly DispatcherTimer _clock;
    private DateTimeOffset _sessionStart;

    public MainViewModel(AppBackend engine)
    {
        _engine = engine;
        _engine.Changed += Publish;
        _engine.LogAdded += entry => Dispatcher.UIThread.Post(() =>
        {
            Logs.Insert(0, new LogRow { Time = entry.Time, Level = entry.Level, Message = entry.Message });
            while (Logs.Count > 400) Logs.RemoveAt(Logs.Count - 1);
        });

        _clock = new DispatcherTimer(TimeSpan.FromMilliseconds(500), DispatcherPriority.Background, (_, _) => Tick());
        _clock.Start();

        Publish();
    }

    public AppBackend Engine => _engine;

    // ---------------------------------------------------------------- shell
    private string _section = "connection";
    public string Section
    {
        get => _section;
        set
        {
            if (!Set(ref _section, value)) return;
            Raise(nameof(IsConnectionPage));
            Raise(nameof(IsLocationsPage));
            Raise(nameof(IsActivityPage));
            Raise(nameof(IsSettingsPage));
            Raise(nameof(IsAccountPage));
            Raise(nameof(PageTitle));
            Raise(nameof(PageSubtitle));
            OnSectionChanged?.Invoke();
        }
    }

    public event Action? OnSectionChanged;

    public bool IsConnectionPage => Section == "connection";
    public bool IsLocationsPage => Section == "locations";
    public bool IsActivityPage => Section == "activity";
    public bool IsSettingsPage => Section == "settings";
    public bool IsAccountPage => Section == "account";

    public string PageTitle => Section switch
    {
        "locations" => "Locations",
        "activity" => "Activity",
        "settings" => "Settings",
        "account" => "Account",
        _ => "Connection"
    };

    public string PageSubtitle => Section switch
    {
        "locations" => "Pick where the internet should think you are.",
        "activity" => "Live throughput and everything this device has transferred.",
        "settings" => "Network, protocol and privacy behaviour.",
        "account" => "Firefox Account and plan details.",
        _ => "One switch between you and the open network."
    };

    // ---------------------------------------------------------------- connection state
    public ConnState State => _engine.State;
    public bool IsConnected => State == ConnState.Connected;
    public bool IsConnecting => State == ConnState.Connecting;
    public bool IsError => State == ConnState.Error;
    public bool IsIdle => State == ConnState.Disconnected;

    public string StateLabel => State switch
    {
        ConnState.Connected => "CONNECTED",
        ConnState.Connecting => "CONNECTING",
        ConnState.Error => "ATTENTION",
        _ => "DISCONNECTED"
    };

    public string StateHeadline => State switch
    {
        ConnState.Connected => "You are protected",
        ConnState.Connecting => "Securing the tunnel",
        ConnState.Error => "The tunnel dropped",
        _ => "Not protected"
    };

    public string StateDetail
    {
        get
        {
            if (State == ConnState.Error) return _engine.LastError.Length > 0 ? _engine.LastError : "Reconnect to continue safely.";
            if (State == ConnState.Connecting) return _engine.Notice.Length > 0 ? _engine.Notice : "Negotiating with the edge…";
            if (State == ConnState.Connected) return _engine.Current is null
                ? "Traffic is routed through the proxy."
                : $"{_engine.Current.CityName}, {_engine.Current.CountryName}";
            if (_engine.Store.Auth.AccessToken.Length == 0) return "Sign in to a Firefox Account to connect.";
            return _engine.KillSwitchActive ? "Kill switch armed — traffic is blocked until you connect." : "Your traffic follows your normal route.";
        }
    }

    public string PrimaryLabel => State switch
    {
        ConnState.Connected => "DISCONNECT",
        ConnState.Connecting => "CANCEL",
        _ => "CONNECT"
    };

    public string AccentHex => State switch
    {
        ConnState.Connected => "#37D399",
        ConnState.Connecting => "#F97316",
        ConnState.Error => "#EF4444",
        _ => "#F97316"
    };

    public string HeroBrush => State switch
    {
        ConnState.Connected => "#1B3A2F",
        ConnState.Connecting => "#2A1A0C",
        ConnState.Error => "#3A1512",
        _ => "#1E1409"
    };

    // ---------------------------------------------------------------- metrics
    public string DownRate { get; private set; } = "0 KB/s";
    public string UpRate { get; private set; } = "0 KB/s";
    public string SessionTotal { get; private set; } = "0 B";
    public string SessionLabel { get; private set; } = "this session";
    public string Duration { get; private set; } = "0:00";
    public string ExitIp { get; private set; } = "—";
    public string Protocol { get; private set; } = "sing-box · h2";
    public string LocationName { get; private set; } = "Recommended";
    public string LocationSub { get; private set; } = "Fastest available edge";
    public string LocationFlag { get; private set; } = "";
    public string PingLabel { get; private set; } = "";

    public string TodayUsage { get; private set; } = "0 B";
    public string WeekUsage { get; private set; } = "0 B";
    public string MonthUsage { get; private set; } = "0 B";
    public string LifetimeUsage { get; private set; } = "0 B";
    public string SessionUp { get; private set; } = "0 B";
    public string SessionDown { get; private set; } = "0 B";
    public IReadOnlyList<(string label, long bytes)> Days { get; private set; } = Array.Empty<(string, long)>();

    // ---------------------------------------------------------------- protection strip
    public bool KillSwitchOn => _engine.Store.Settings.KillSwitch;
    public bool KillSwitchActive => _engine.KillSwitchActive;
    public bool AutoReconnectOn => _engine.Store.Settings.AutoReconnect;
    public string KillSwitchChip => !KillSwitchOn ? "Kill switch off"
        : KillSwitchActive ? "Kill switch armed"
        : IsConnected || IsConnecting ? "Kill switch on"
        : "Kill switch idle";
    public string AutoReconnectChip => !AutoReconnectOn ? "Auto-reconnect off"
        : _engine.AutoReconnectAttempt > 0 ? $"Reconnecting · try {_engine.AutoReconnectAttempt}"
        : "Auto-reconnect on";
    public bool NetworkUp => _engine.NetworkUp;
    public string NetworkChip => _engine.NetworkUp ? "Network up" : "Network lost";
    public string ServerChip
    {
        get
        {
            var real = _engine.Servers.Count(row => !row.IsAuto);
            if (real == 0) return _engine.Servers.Count == 0 ? "Directory empty" : "Recommended only";
            return real == 1 ? "1 location" : $"{real} locations";
        }
    }

    public ObservableCollection<LogRow> Logs { get; } = new();
    public ObservableCollection<CountryTile> Countries { get; } = new();

    /// <summary>
    /// Empty-state copy for the Locations page. A fresh install has no cached directory,
    /// so the page must explain that instead of rendering a blank canvas.
    /// </summary>
    public string LocationsEmptyTitle => DirectoryState switch
    {
        "failed" => "The location directory could not be loaded",
        "loading" => "Loading the location directory",
        _ => "No locations yet"
    };

    public string LocationsEmptyBody => DirectoryState switch
    {
        "failed" =>
            "Foxify could not reach Mozilla's server directory. Check the connection and refresh.",
        "loading" =>
            "Fetching the current edge list from Mozilla.",
        _ => "Refresh to fetch the current edge list from Mozilla."
    };

    public bool ShowLocationsEmpty =>
        Countries.Count == 0 || Filtered.Count == 0 && Search.Trim().Length > 0;

    public bool ShowLocationsBlank => Countries.Count == 0;

    public bool HasDirectoryError => DirectoryError.Length > 0;

    public string LocationsEmptyFiltered =>
        $"Nothing matches \u201c{Search.Trim()}\u201d.";

    private string _directoryState = "idle";
    /// <summary>idle | loading | ready | failed — drives the Locations empty state.</summary>
    public string DirectoryState
    {
        get => _directoryState;
        private set
        {
            if (!Set(ref _directoryState, value)) return;
            Raise(nameof(LocationsEmptyTitle));
            Raise(nameof(LocationsEmptyBody));
            Raise(nameof(ShowLocationsEmpty));
            Raise(nameof(ShowLocationsBlank));
        }
    }

    private string _directoryError = "";
    public string DirectoryError
    {
        get => _directoryError;
        private set
        {
            if (!Set(ref _directoryError, value)) return;
            Raise(nameof(HasDirectoryError));
        }
    }
    public ObservableCollection<CountryTile> Filtered { get; } = new();

    private string _search = "";
    public string Search
    {
        get => _search;
        set
        {
            if (!Set(ref _search, value)) return;
            RebuildFilter();
            Raise(nameof(ShowLocationsEmpty));
            Raise(nameof(LocationsEmptyFiltered));
        }
    }

    private string _countryFilter = "all";
    public string CountryFilter
    {
        get => _countryFilter;
        set { if (Set(ref _countryFilter, value)) RebuildFilter(); }
    }

    // ---------------------------------------------------------------- account
    public bool SignedIn => _engine.Store.Auth.AccessToken.Length > 0;
    public string AccountEmail => SignedIn ? _engine.Store.Auth.Email : "Not signed in";
    public string AccountInitial => SignedIn && AccountEmail.Length > 0 ? AccountEmail[..1].ToUpperInvariant() : "?";
    public string PlanLabel
    {
        get
        {
            var auth = _engine.Store.Auth;
            if (!SignedIn) return "No account";
            if (auth.Unlimited) return "Unlimited";
            if (auth.QuotaMax > 0) return ByteFormat.Text(auth.QuotaLeft) + " left";
            return "Free";
        }
    }

    // ---------------------------------------------------------------- settings (editable copies)
    private Settings _settingsDraft = new();
    public Settings SettingsDraft
    {
        get => _settingsDraft;
        private set => Set(ref _settingsDraft, value);
    }

    public bool SettingsDirty { get; private set; }

    // ---------------------------------------------------------------- publish
    public void Publish()
    {
        if (!Dispatcher.UIThread.CheckAccess())
        {
            Dispatcher.UIThread.Post(Publish);
            return;
        }

        var traffic = _engine.State == ConnState.Connected ? _engine.Traffic : new TrafficSnapshot();
        DownRate = ByteFormat.Rate(traffic.RxRate);
        UpRate = ByteFormat.Rate(traffic.TxRate);
        SessionDown = ByteFormat.Text(_engine.Usage.SessionDownload);
        SessionUp = ByteFormat.Text(_engine.Usage.SessionUpload);
        SessionTotal = IsConnected || IsConnecting
            ? ByteFormat.Text(_engine.Usage.SessionBytes)
            : "0 B";
        SessionLabel = IsConnected || IsConnecting ? "this session" : "idle";
        if (IsConnected) _sessionStart = _engine.ConnectedSince ?? DateTimeOffset.UtcNow;
        Duration = IsConnected
            ? ByteFormat.Clock(DateTimeOffset.UtcNow - _sessionStart)
            : "0:00";
        ExitIp = State == ConnState.Connected && _engine.ExitIp.Length > 0 ? _engine.ExitIp : "—";
        Protocol = _engine.Current?.Host is { Length: > 0 } host ? $"sing-box · {host}" : "sing-box · h2";

        LocationName = _engine.Current is null
            ? (_engine.SelectedCountry == "REC" ? "Recommended" : _engine.SelectedCountry)
            : _engine.Current.CityName.Length > 0 ? _engine.Current.CityName : _engine.Current.CountryName;
        LocationSub = _engine.Current is null
            ? "Fastest available edge"
            : _engine.Current.CountryName;
        LocationFlag = FlagPath(_engine.Current?.CountryCode ?? (_engine.SelectedCountry == "REC" ? "" : _engine.SelectedCountry));
        PingLabel = _engine.Current is not null && _engine.Pings.TryGetValue(_engine.Current.CountryCode + "|", out var ping) ? ping : "";

        var periods = _engine.Usage.Periods();
        TodayUsage = ByteFormat.Text(periods.Today);
        WeekUsage = ByteFormat.Text(periods.Week);
        MonthUsage = ByteFormat.Text(periods.Month);
        LifetimeUsage = ByteFormat.Text(_engine.Usage.TotalBytes);
        Days = BuildDays();

        Raise(nameof(State));
        Raise(nameof(IsConnected));
        Raise(nameof(IsConnecting));
        Raise(nameof(IsError));
        Raise(nameof(IsIdle));
        Raise(nameof(StateLabel));
        Raise(nameof(StateHeadline));
        Raise(nameof(StateDetail));
        Raise(nameof(PrimaryLabel));
        Raise(nameof(AccentHex));
        Raise(nameof(HeroBrush));
        Raise(nameof(DownRate));
        Raise(nameof(UpRate));
        Raise(nameof(SessionTotal));
        Raise(nameof(SessionLabel));
        Raise(nameof(SessionUp));
        Raise(nameof(SessionDown));
        Raise(nameof(Duration));
        Raise(nameof(ExitIp));
        Raise(nameof(Protocol));
        Raise(nameof(LocationName));
        Raise(nameof(LocationSub));
        Raise(nameof(LocationFlag));
        Raise(nameof(PingLabel));
        Raise(nameof(TodayUsage));
        Raise(nameof(WeekUsage));
        Raise(nameof(MonthUsage));
        Raise(nameof(LifetimeUsage));
        Raise(nameof(Days));
        Raise(nameof(KillSwitchOn));
        Raise(nameof(KillSwitchActive));
        Raise(nameof(AutoReconnectOn));
        Raise(nameof(KillSwitchChip));
        Raise(nameof(AutoReconnectChip));
        Raise(nameof(NetworkUp));
        Raise(nameof(NetworkChip));
        Raise(nameof(ServerChip));
        Raise(nameof(SignedIn));
        Raise(nameof(AccountEmail));
        Raise(nameof(AccountInitial));
        Raise(nameof(PlanLabel));
        ChangedForView?.Invoke();
    }

    /// <summary>Raised after every engine update so views can refresh custom-drawn surfaces.</summary>
    public event Action? ChangedForView;

    private void Tick()
    {
        if (IsConnected)
        {
            Duration = ByteFormat.Clock(DateTimeOffset.UtcNow - _sessionStart);
            Raise(nameof(Duration));
        }
    }

    private IReadOnlyList<(string label, long bytes)> BuildDays()
    {
        var days = new List<(string, long)>();
        var today = DateTime.Now;
        for (var offset = 13; offset >= 0; offset--)
        {
            var day = today.AddDays(-offset);
            days.Add((day.ToString("ddd").Substring(0, 2), _engine.Usage.BytesOn(day)));
        }
        return days;
    }

    /// <summary>
    /// Maps a directory country code to a bundled flag asset. Mozilla mostly publishes
    /// two-letter codes, but older cached directories carry three-letter ones, so both
    /// are normalised. Unknown codes simply have no flag and the UI falls back to a globe.
    /// </summary>
    public static string FlagPath(string code)
    {
        if (code.Length == 3) code = Iso3.ToIso2(code);
        if (code.Length != 2) return "";
        code = code.ToLowerInvariant();
        var uri = $"avares://Foxify.UI/Assets/Flags/{code}.png";
        return uri;
    }

    // ---------------------------------------------------------------- commands
    public async Task ToggleConnectionAsync()
    {
        if (State is ConnState.Connected or ConnState.Connecting) await _engine.DisconnectSafelyAsync();
        else if (State == ConnState.Error) await _engine.ReconnectAsync("manual retry", userInitiated: true);
        else await _engine.ConnectAsync();
        Publish();
    }

    public async Task RefreshAsync()
    {
        if (_refreshing) return;
        _refreshing = true;
        DirectoryState = Countries.Count == 0 ? "loading" : "ready";
        RebuildTiles();
        try
        {
            var ok = await _engine.RefreshServersAsync();
            DirectoryError = ok ? "" : _engine.Directory.LastError;
            _engine.RefreshRows();
            RebuildTiles();
            DirectoryState = Countries.Count == 0 ? "failed" : "ready";
            if (Countries.Count > 0)
            {
                await _engine.MeasureLatencyAsync();
                RebuildTiles();
            }
        }
        catch (Exception ex)
        {
            DirectoryError = ex.Message;
            DirectoryState = Countries.Count == 0 ? "failed" : "ready";
        }
        finally
        {
            _refreshing = false;
            Publish();
        }
    }

    private bool _refreshing;

    public void RebuildTiles()
    {
        Countries.Clear();
        foreach (var row in _engine.Servers)
        {
            Countries.Add(new CountryTile
            {
                Code = row.CountryCode,
                Name = row.Name,
                Sub = row.Sub,
                // "Favourites" is a user collection, not a row kind, so the auto row is a
                // normal location and only visible through the favourite flag.
                Group = row.IsCity ? "cities" : "countries",
                Favourite = row.IsAuto || FavoriteLocations.Contains(_engine.Store.Settings.FavoriteCountries, row.CountryCode),
                Flag = FlagPath(row.CountryCode),
                IsAuto = row.IsAuto,
                IsCity = row.IsCity,
                Ping = row.Ping,
                Selected = row.CountryCode == _engine.SelectedCountry
                          && (row.CityCode.Length == 0 || row.CityCode == _engine.SelectedCity)
            });
        }
        RebuildFilter();
        Raise(nameof(ShowLocationsEmpty));
        Raise(nameof(ShowLocationsBlank));
        Raise(nameof(LocationsEmptyTitle));
        Raise(nameof(LocationsEmptyBody));
    }

    public void RebuildFilter()
    {
        Filtered.Clear();
        var query = Search.Trim();
        foreach (var tile in Countries)
        {
            if (CountryFilter == "countries" && tile.Group != "countries") continue;
            if (CountryFilter == "cities" && tile.Group != "cities") continue;
            if (CountryFilter == "favourites" && !tile.Favourite) continue;
            if (query.Length > 0
                && !tile.Name.Contains(query, StringComparison.OrdinalIgnoreCase)
                && !tile.Sub.Contains(query, StringComparison.OrdinalIgnoreCase)
                && !tile.Code.Contains(query, StringComparison.OrdinalIgnoreCase)) continue;
            Filtered.Add(tile);
        }
        Raise(nameof(ShowLocationsEmpty));
    }

    public void SelectTile(CountryTile tile)
    {
        foreach (var item in Countries) item.Selected = false;
        tile.Selected = true;
        if (tile.IsAuto)
        {
            _engine.SelectedCountry = "REC";
            _engine.SelectedCity = "";
        }
        else
        {
            _engine.SelectedCountry = tile.Code;
            _engine.SelectedCity = tile.IsCity ? tile.Sub : "";
        }
        var settings = _engine.Store.Settings;
        settings.CountryCode = _engine.SelectedCountry;
        settings.CityCode = _engine.SelectedCity;
        _engine.SaveSettings(settings);
        Raise(nameof(LocationName));
        Publish();
    }

    public void LoadSettingsDraft()
    {
        SettingsDraft = _engine.Store.Settings.Clone();
        Raise(nameof(SettingsDraft));
    }

    public void SaveSettingsNow()
    {
        _engine.SaveSettings(SettingsDraft);
        SettingsDirty = false;
        Raise(nameof(SettingsDirty));
        Publish();
    }

    public void ApplySettings(Action<Settings> mutate)
    {
        mutate(SettingsDraft);
        SettingsDirty = true;
        Raise(nameof(SettingsDirty));
        Raise(nameof(SettingsDraft));
    }

    public void Dispose()
    {
        _clock.Stop();
        _engine.Changed -= Publish;
    }
}
