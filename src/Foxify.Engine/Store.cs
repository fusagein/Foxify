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
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Foxify.Engine;

/// <summary>Non-secret preferences are JSON; secrets are DPAPI protected for the current Windows user.</summary>
public sealed class Store
{
    private static readonly JsonSerializerOptions Json = new()
    {
        WriteIndented = true,
        PropertyNamingPolicy = JsonNamingPolicy.SnakeCaseLower,
        PropertyNameCaseInsensitive = true
    };
    private static readonly byte[] AuthEntropy = Encoding.UTF8.GetBytes("Foxify/Windows/Auth/v1");
    private static readonly byte[] ProxyEntropy = Encoding.UTF8.GetBytes("Foxify/Windows/ProxySecret/v1");
    public string DataDir { get; }
    private readonly string _settingsPath, _authPath, _proxySecretPath;
    private readonly object _gate = new();
    private Settings _settings;
    private AuthData _auth;

    public Store(string? dataDir = null)
    {
        DataDir = dataDir ?? DefaultDataDir();
        Directory.CreateDirectory(DataDir);
        _settingsPath = Path.Combine(DataDir, "settings.json");
        _authPath = Path.Combine(DataDir, "auth.protected");
        _proxySecretPath = Path.Combine(DataDir, "proxy-secret.protected");
        _settings = ReadJson<Settings>(_settingsPath) ?? new Settings();
        SettingsMigration.Apply(_settings);
        // Ignore any legacy plaintext password. It must not be copied forward silently.
        _settings.LocalProxyPassword = ReadSecret<string>(_proxySecretPath, ProxyEntropy) ?? "";
        _auth = ReadSecret<AuthData>(_authPath, AuthEntropy) ?? new AuthData();
    }

    public static string DefaultDataDir()
    {
        if (OperatingSystem.IsWindows())
        {
            var appData = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
            return Path.Combine(string.IsNullOrEmpty(appData) ? "." : appData, "Foxify");
        }
        var xdg = Environment.GetEnvironmentVariable("XDG_CONFIG_HOME");
        var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        return Path.Combine(string.IsNullOrEmpty(xdg) ? Path.Combine(home, ".config") : xdg, "Foxify");
    }

    public Settings Settings => _settings;
    public AuthData Auth => _auth;

    public void SaveSettings(Settings s)
    {
        lock (_gate)
        {
            var clone = s.Clone();
            var withoutSecret = clone.Clone();
            withoutSecret.LocalProxyPassword = "";
            if (clone.LocalProxyPassword.Length > 0) WriteSecret(_proxySecretPath, clone.LocalProxyPassword, ProxyEntropy);
            else if (File.Exists(_proxySecretPath)) File.Delete(_proxySecretPath);
            AtomicWrite(_settingsPath, JsonSerializer.SerializeToUtf8Bytes(withoutSecret, Json));
            _settings = clone;
        }
    }

    public void SaveAuth(AuthData a)
    {
        lock (_gate)
        {
            WriteSecret(_authPath, a, AuthEntropy);
            _auth = a;
        }
    }

    public void ClearAuth()
    {
        lock (_gate)
        {
            _auth = new AuthData();
            if (File.Exists(_authPath)) File.Delete(_authPath);
        }
    }

    private static T? ReadJson<T>(string path) where T : class
    {
        try { return File.Exists(path) ? JsonSerializer.Deserialize<T>(File.ReadAllBytes(path), Json) : null; }
        catch { return null; }
    }

    private static T? ReadSecret<T>(string path, byte[] entropy) where T : class
    {
        if (!File.Exists(path)) return null;
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Protected secret storage requires Windows.");
        var clear = ProtectedData.Unprotect(File.ReadAllBytes(path), entropy, DataProtectionScope.CurrentUser);
        try { return JsonSerializer.Deserialize<T>(clear, Json); }
        finally { CryptographicOperations.ZeroMemory(clear); }
    }

    private static void WriteSecret<T>(string path, T value, byte[] entropy)
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Protected secret storage requires Windows.");
        var clear = JsonSerializer.SerializeToUtf8Bytes(value, Json);
        try
        {
            var encrypted = ProtectedData.Protect(clear, entropy, DataProtectionScope.CurrentUser);
            AtomicWrite(path, encrypted);
        }
        finally { CryptographicOperations.ZeroMemory(clear); }
    }

    private static void AtomicWrite(string path, byte[] bytes)
    {
        var tmp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.WriteAllBytes(tmp, bytes);
            File.Move(tmp, path, true);
        }
        finally { if (File.Exists(tmp)) File.Delete(tmp); }
    }
}
