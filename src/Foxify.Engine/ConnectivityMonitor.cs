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
using System.Net.NetworkInformation;
using System.Threading;
using System.Threading.Tasks;

namespace Foxify.Engine;

/// <summary>
/// Watches for two events the UI used to ignore: the machine losing (and later
/// regaining) a usable network, and a local-network change while a tunnel is up
/// (new Wi-Fi network, cable plugged in, wake from sleep).
///
/// It deliberately reports *events*; deciding what to do with them — reconnect,
/// log, ignore — belongs to <see cref="AppBackend"/>.
/// </summary>
public sealed class ConnectivityMonitor : IDisposable
{
    private readonly Action<string> _log;
    private readonly Timer _timer;
    private bool? _lastUp;
    private string _lastSignature = "";
    private int _busy;

    /// <summary>Raised when the machine goes from "has network" to "no network".</summary>
    public event Action? WentOffline;

    /// <summary>Raised when a network becomes usable again after being down.</summary>
    public event Action? CameOnline;

    /// <summary>Raised when the set of usable interfaces changes while the network stayed up.</summary>
    public event Action<string>? NetworkChanged;

    public ConnectivityMonitor(Action<string> log, TimeSpan? interval = null)
    {
        _log = log;
        var period = interval ?? TimeSpan.FromSeconds(5);
        _timer = new Timer(_ => Poll(), null, period, period);
    }

    public static (bool up, string signature) Snapshot()
    {
        try
        {
            var usable = 0;
            var parts = new System.Collections.Generic.List<string>();
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus != OperationalStatus.Up) continue;
                if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
                // The tunnel adapter is ours: it appears and disappears with the core, and a
                // signature that included it would report "the network changed" every time
                // the tunnel starts or stops — an endless reconnect loop.
                if (string.Equals(nic.Name, CoreConfig.TunInterfaceName, StringComparison.OrdinalIgnoreCase)) continue;
                var properties = nic.GetIPProperties();
                var hasAddress = false;
                foreach (var address in properties.UnicastAddresses)
                {
                    if (address.Address.AddressFamily is System.Net.Sockets.AddressFamily.InterNetwork
                        or System.Net.Sockets.AddressFamily.InterNetworkV6)
                    {
                        if (System.Net.IPAddress.IsLoopback(address.Address)) continue;
                        if (address.Address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork
                            && address.Address.ToString().StartsWith("169.254.", StringComparison.Ordinal)) continue;
                        hasAddress = true;
                    }
                }
                if (!hasAddress) continue;
                usable++;
                parts.Add(nic.Id);
            }
            parts.Sort(StringComparer.Ordinal);
            return (usable > 0, string.Join(',', parts));
        }
        catch
        {
            return (true, "");
        }
    }

    private void Poll()
    {
        if (Interlocked.Exchange(ref _busy, 1) == 1) return;
        try
        {
            var (up, signature) = Snapshot();
            var previousUp = _lastUp;
            _lastUp = up;

            if (previousUp is null)
            {
                _lastSignature = signature;
                return;
            }

            if (previousUp == true && !up)
            {
                _log("Network connection lost.");
                SafeInvoke(WentOffline);
            }
            else if (previousUp == false && up)
            {
                _log("Network connection is back.");
                _lastSignature = signature;
                SafeInvoke(CameOnline);
            }
            else if (up && signature != _lastSignature)
            {
                _lastSignature = signature;
                SafeInvoke(() => NetworkChanged?.Invoke(signature));
            }
        }
        finally
        {
            Interlocked.Exchange(ref _busy, 0);
        }
    }

    private void SafeInvoke(Action? action)
    {
        try { action?.Invoke(); } catch (Exception ex) { _log("Network event handler failed: " + ex.Message); }
    }

    public void Dispose() => _timer.Dispose();
}
