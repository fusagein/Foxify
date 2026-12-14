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
using Microsoft.Win32;

namespace Foxify.Engine;

/// <summary>Windows registry adapter for the journaled proxy lease.</summary>
public sealed class WindowsProxySettings : IProxySettings
{
    private const string Key = @"Software\Microsoft\Windows\CurrentVersion\Internet Settings";
    public ProxyValue Read(string name)
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        using var key = Registry.CurrentUser.OpenSubKey(Key, false) ?? throw new InvalidOperationException("Internet Settings unavailable");
        if (Array.IndexOf(key.GetValueNames(), name) < 0) return ProxyValue.Missing();
        var kind = key.GetValueKind(name);
        var value = key.GetValue(name, null, RegistryValueOptions.DoNotExpandEnvironmentNames);
        return kind switch
        {
            RegistryValueKind.DWord when value is int n => ProxyValue.Number(n),
            RegistryValueKind.String when value is string s => ProxyValue.Text(s),
            _ => throw new InvalidOperationException($"Unsupported existing registry type for {name}; no proxy changes made.")
        };
    }
    public void Write(string name, ProxyValue value)
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        using var key = Registry.CurrentUser.CreateSubKey(Key, true) ?? throw new InvalidOperationException("Internet Settings unavailable");
        if (!value.Exists) key.DeleteValue(name, false);
        else if (value.Kind == "DWord") key.SetValue(name, int.Parse(value.Value, System.Globalization.CultureInfo.InvariantCulture), RegistryValueKind.DWord);
        else if (value.Kind == "String") key.SetValue(name, value.Value, RegistryValueKind.String);
        else throw new InvalidOperationException("Unsupported registry value type");
        key.Flush();
    }
    public void NotifyChanged()
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        Native.InternetSetOption(IntPtr.Zero, 39, IntPtr.Zero, 0);
        Native.InternetSetOption(IntPtr.Zero, 37, IntPtr.Zero, 0);
    }
    private static class Native
    {
        [System.Runtime.InteropServices.DllImport("wininet.dll", SetLastError = true)]
        internal static extern bool InternetSetOption(IntPtr internet, int option, IntPtr buffer, int length);
    }
}
