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
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text.Json;
using System.Threading;

namespace Foxify.Engine;

/// <summary>Approximate traffic reported by the local core, not account quota or wire bytes.</summary>
public sealed class UsageTracker
{
    private readonly object _gate = new();
    private readonly string _path;
    private readonly Func<DateTime> _localNow;
    private readonly Dictionary<string, long> _days = new(StringComparer.Ordinal);
    private long _total, _session, _sessionUp, _sessionDown, _lastUp, _lastDown;
    private int _hasCounters;
    private Dictionary<string,long> _daySnapshot = new(StringComparer.Ordinal);
    private DateTime _lastWrite = DateTime.UtcNow;
    private DateTime _trackingSince;
    public long TotalBytes => Interlocked.Read(ref _total);
    public long SessionBytes => Interlocked.Read(ref _session);
    public long SessionUpload => Interlocked.Read(ref _sessionUp);
    public long SessionDownload => Interlocked.Read(ref _sessionDown);
    public bool HasSessionCounters => Volatile.Read(ref _hasCounters) != 0;
    public UsageTracker(string dir, Func<DateTime>? localNow = null)
    {
        _localNow = localNow ?? (() => DateTime.Now);
        _trackingSince = _localNow();
        _path = Path.Combine(dir, "usage.json");
        try
        {
            var data = File.Exists(_path) ? JsonSerializer.Deserialize<UsageFile>(File.ReadAllText(_path)) : null;
            _total = Math.Max(0, data?.TotalBytes ?? 0); // preserve the old lifetime total
            if (data?.TrackingSince is DateTime since) _trackingSince = since;
            if (data?.Days != null) foreach (var (key, value) in data.Days)
                if (DateOnly.TryParseExact(key, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out _) && value >= 0) _days[key] = value;
        }
        catch { /* old/corrupt history cannot be reconstructed */ }
        _daySnapshot = new Dictionary<string,long>(_days, StringComparer.Ordinal);
    }
    public void StartSession() { lock (_gate) { _session = _sessionUp = _sessionDown = _lastUp = _lastDown = 0; Volatile.Write(ref _hasCounters, 0); } }
    public void StartCounterSource() { lock (_gate) { _lastUp = 0; _lastDown = 0; } }
    private static long Add(long a, long b) => b > long.MaxValue - a ? long.MaxValue : a + b;
    public void Observe(long up, long down)
    {
        if (up < 0 || down < 0) return;
        lock (_gate)
        {
            var du = up > _lastUp ? up - _lastUp : 0;
            var dd = down > _lastDown ? down - _lastDown : 0;
            _lastUp = Math.Max(_lastUp, up); _lastDown = Math.Max(_lastDown, down);
            var delta = Add(du, dd); _total = Add(_total, delta); _session = Add(_session, delta);
            _sessionUp = Add(_sessionUp, du); _sessionDown = Add(_sessionDown, dd); Volatile.Write(ref _hasCounters, 1);
            if (delta > 0)
            {
                var key = _localNow().ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
                _days.TryGetValue(key, out var previous); _days[key] = Add(previous, delta);
                Volatile.Write(ref _daySnapshot, new Dictionary<string,long>(_days, StringComparer.Ordinal));
                if (DateTime.UtcNow - _lastWrite >= TimeSpan.FromSeconds(5)) SaveLocked();
            }
        }
    }
    // UI reads an immutable snapshot and never waits behind metering disk I/O.
    public PeriodUsage Periods()
    {
        var today = DateOnly.FromDateTime(_localNow());
        var monday = today.AddDays(-(((int)today.DayOfWeek + 6) % 7));
        var month = new DateOnly(today.Year, today.Month, 1);
        long day = 0, week = 0, monthly = 0;
        foreach (var (key, value) in Volatile.Read(ref _daySnapshot))
        {
            if (!DateOnly.TryParseExact(key, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var date)) continue;
            if (date == today) day = Add(day, value);
            if (date >= monday && date <= today) week = Add(week, value);
            if (date >= month && date <= today) monthly = Add(monthly, value);
        }
        return new PeriodUsage(day, week, monthly, _trackingSince);
    }
    /// <summary>Bytes recorded for one local calendar day (0 when untracked).</summary>
    public long BytesOn(DateTime localDay)
    {
        var key = localDay.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        return Volatile.Read(ref _daySnapshot).TryGetValue(key, out var value) ? value : 0;
    }
    public void Flush() { lock (_gate) SaveLocked(); }
    private void SaveLocked()
    {
        var tmp = _path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try { Directory.CreateDirectory(Path.GetDirectoryName(_path)!); File.WriteAllText(tmp, JsonSerializer.Serialize(new UsageFile { TotalBytes = _total, TrackingSince = _trackingSince, Days = _days })); File.Move(tmp, _path, true); _lastWrite = DateTime.UtcNow; }
        catch { /* Metering must not take down the connection. */ }
        finally { try { if (File.Exists(tmp)) File.Delete(tmp); } catch { } }
    }
    private sealed class UsageFile { public long TotalBytes { get; set; } public DateTime? TrackingSince { get; set; } public Dictionary<string,long>? Days { get; set; } }
}
public sealed record PeriodUsage(long Today, long Week, long Month, DateTime TrackingSince);
