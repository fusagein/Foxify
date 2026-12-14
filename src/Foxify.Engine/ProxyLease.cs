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
using System.IO;
using System.Text.Json;

namespace Foxify.Engine;

/// <summary>Minimal proxy registry surface, injectable to test recovery without changing a real machine.</summary>
public interface IProxySettings
{
    ProxyValue Read(string name);
    void Write(string name, ProxyValue value);
    void NotifyChanged();
}

/// <summary>Only the integer and string kinds used by Internet Settings are supported.</summary>
public sealed record ProxyValue(bool Exists, string Kind, string Value)
{
    public static ProxyValue Missing() => new(false, "", "");
    public static ProxyValue Number(int value) => new(true, "DWord", value.ToString(System.Globalization.CultureInfo.InvariantCulture));
    public static ProxyValue Text(string value) => new(true, "String", value);
}

/// <summary>
/// Journals previous proxy values before touching them. Recovery restores only values that
/// still match what we set, preserving subsequent changes by the user or another app.
/// This primitive has not yet been wired into the release and needs Windows integration tests.
/// </summary>
public sealed class ProxyLease
{
    public sealed record Entry(string Name, ProxyValue Original, ProxyValue Applied);
    public sealed record Journal(int Version, List<Entry> Entries);
    private readonly object _gate = new();
    private readonly IProxySettings _settings;
    private readonly string _journalPath;

    public ProxyLease(IProxySettings settings, string journalPath)
    { _settings = settings; _journalPath = journalPath; }

    public void Acquire(int port) { lock (_gate) AcquireLocked(port); }
    private void AcquireLocked(int port)
    {
        if (port is < 1 or > 65535) throw new ArgumentOutOfRangeException(nameof(port));
        if (File.Exists(_journalPath)) throw new InvalidOperationException("Restore the previous proxy lease before applying another one.");
        var entries = new List<Entry>
        {
            new("ProxyEnable", _settings.Read("ProxyEnable"), ProxyValue.Number(1)),
            new("ProxyServer", _settings.Read("ProxyServer"), ProxyValue.Text($"127.0.0.1:{port}")),
            new("ProxyOverride", _settings.Read("ProxyOverride"), ProxyValue.Text("localhost;127.*;<local>"))
        };
        foreach (var entry in entries)
            if (!Supported(entry.Original)) throw new InvalidDataException("Unsupported existing proxy registry value; no changes made.");
        WriteJournal(new Journal(1, entries));
        try
        {
            // Write address first, then enable, so a partial update never points at the old server.
            _settings.Write(entries[1].Name, entries[1].Applied);
            _settings.Write(entries[2].Name, entries[2].Applied);
            _settings.Write(entries[0].Name, entries[0].Applied);
            _settings.NotifyChanged();
        }
        catch
        {
            // Journal stays on disk even if recovery itself fails.
            try { Restore(); } catch { }
            throw;
        }
    }

    public bool Restore() { lock (_gate) return RestoreLocked(); }
    private bool RestoreLocked()
    {
        if (!File.Exists(_journalPath)) return false;
        var journal = JsonSerializer.Deserialize<Journal>(File.ReadAllBytes(_journalPath));
        if (journal is null || journal.Version != 1 || journal.Entries.Count != 3)
            throw new InvalidDataException("Invalid proxy recovery journal; refusing to alter proxy settings.");
        // Validate allowed names, values and uniqueness before touching system settings.
        var names = new HashSet<string>(StringComparer.Ordinal);
        foreach (var e in journal.Entries)
        {
            if ((e.Name != "ProxyEnable" && e.Name != "ProxyServer" && e.Name != "ProxyOverride") || !names.Add(e.Name))
                throw new InvalidDataException("Invalid proxy recovery entry.");
            if (!Supported(e.Original) || !Supported(e.Applied)) throw new InvalidDataException("Invalid proxy value in recovery journal.");
        }
        // Restore server and bypass first, enable flag last.
        foreach (var name in new[] { "ProxyServer", "ProxyOverride", "ProxyEnable" })
        {
            var e = journal.Entries.Find(x => x.Name == name)!;
            if (_settings.Read(e.Name) == e.Applied) _settings.Write(e.Name, e.Original);
        }
        _settings.NotifyChanged();
        File.Delete(_journalPath);
        return true;
    }

    private static bool Supported(ProxyValue v) => v is not null && (!v.Exists || v.Kind is "DWord" or "String");
    private void WriteJournal(Journal journal)
    {
        var parent = Path.GetDirectoryName(_journalPath);
        if (!string.IsNullOrEmpty(parent)) Directory.CreateDirectory(parent);
        var tmp = _journalPath + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            using (var f = new FileStream(tmp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            { JsonSerializer.Serialize(f, journal); f.Flush(true); }
            File.Move(tmp, _journalPath, false);
        }
        finally { if (File.Exists(tmp)) File.Delete(tmp); }
    }
}
