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
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net.Sockets;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace Foxify.Engine;

/// <summary>
/// Unpacks the embedded sing-box core, writes core.json, runs and supervises
/// the process, streams its log and reads live traffic from the Clash API.
/// </summary>
public sealed class CoreSupervisor
{
    private readonly string _dataDir;
    private readonly object _gate = new();
    private Process? _process;
    private int _controllerPort;
    private string? _controllerSecret;
    private static readonly HttpClient ControlClient = new(new HttpClientHandler { UseProxy = false }) { Timeout = TimeSpan.FromSeconds(8) };
    private CancellationTokenSource? _cts;
    private DateTimeOffset _startedAt;

    public event Action<LogEntry>? Log;
    public event Action<TrafficSnapshot>? Traffic;
    public event Action<string>? Exited;

    public bool IsRunning { get { lock (_gate) return _process is { HasExited: false }; } }

    /// <summary>Full path of the unpacked core binary (used by the kill switch rule).</summary>
    public string CorePath => Path.Combine(_dataDir, "core", "sing-box.exe");
    public long ConnectedSeconds => IsRunning ? (long)(DateTimeOffset.UtcNow - _startedAt).TotalSeconds : 0;

    private readonly Func<string, Stream?> _asset;
    /// <param name="dataDir">Writable data directory for the unpacked core.</param>
    /// <param name="asset">Resolves "core/sing-box.exe" and "core/wintun.dll" to a readable stream.</param>
    public CoreSupervisor(string dataDir, Func<string, Stream?> asset)
    {
        _dataDir = dataDir;
        _asset = asset;
    }

    private void Emit(string level, string message)
    {
        var now = DateTime.Now;
        Log?.Invoke(new LogEntry
        {
            Time = now.ToString("HH:mm:ss"), Timestamp = now.ToString("yyyy-MM-dd HH:mm:ss"),
            Level = level, Message = message
        });
    }

    public async Task<(string corePath, string wintunPath)> EnsureCoreAsync()
    {
        var dir = Path.Combine(_dataDir, "core");
        Directory.CreateDirectory(dir);
        var corePath = Path.Combine(dir, "sing-box.exe");
        var wintunPath = Path.Combine(dir, "wintun.dll");
        await UnpackAsync("core/sing-box.exe", corePath);
        await UnpackAsync("core/wintun.dll", wintunPath);
        return (corePath, wintunPath);
    }

    /// <summary>
    /// True when the tunnel adapter exists and is up. The check is deliberately about the
    /// adapter and nothing else: `auto_route` adds its routes in the same start stage that
    /// creates the adapter, so an adapter that is up means the routes were added. What a
    /// gateway address cannot tell you is whether the route won, and that is what the
    /// diagnostics' route report is for (it reads the actual 0.0.0.0/0 metric).
    /// </summary>
    private static bool TunAdapterReady()
    {
        try
        {
            return System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces()
                .Any(n => string.Equals(n.Name, CoreConfig.TunInterfaceName, StringComparison.OrdinalIgnoreCase)
                          && n.OperationalStatus == System.Net.NetworkInformation.OperationalStatus.Up);
        }
        catch { return false; }
    }

    private async Task UnpackAsync(string assetName, string path)
    {
        try
        {
            using var src = _asset(assetName) ?? throw new IOException("Asset is not embedded: " + assetName);
            using var buffer = new MemoryStream();
            await src.CopyToAsync(buffer);
            var embedded = buffer.ToArray();
            var expected = System.Security.Cryptography.SHA256.HashData(embedded);
            if (File.Exists(path))
            {
                using var current = File.OpenRead(path);
                if (System.Security.Cryptography.CryptographicOperations.FixedTimeEquals(expected, System.Security.Cryptography.SHA256.HashData(current))) return;
            }
            var temp = path + ".new";
            await File.WriteAllBytesAsync(temp, embedded);
            File.Move(temp, path, true);
        }
        catch (Exception ex) { throw new IOException("Could not verify the embedded core asset: " + assetName, ex); }
    }

    public async Task<bool> StartAsync(Settings s, Candidate cand, string pass)
    {
        Stop();
        if (!OperatingSystem.IsWindows())
        {
            Emit("warn", "The tunnel core is Windows-only; running in UI preview mode.");
            return false;
        }
        try
        {
            var probe = new TcpListener(System.Net.IPAddress.Loopback, s.MixedPort);
            try { probe.Start(); } finally { probe.Stop(); }
            var (corePath, wintunPath) = await EnsureCoreAsync();
            if (s.TunEnabled && !File.Exists(wintunPath)) throw new IOException("The Wintun driver is missing.");
            if (!File.Exists(corePath)) { Emit("error", "Embedded tunnel core is missing."); return false; }

            var ctrlPort = FreePort();
            var controllerSecret = Convert.ToHexString(System.Security.Cryptography.RandomNumberGenerator.GetBytes(32));
            var config = CoreConfig.Build(s, cand, pass, ctrlPort, controllerSecret: controllerSecret);

            var psi = new ProcessStartInfo(corePath)
            {
                UseShellExecute = false, CreateNoWindow = true,
                RedirectStandardOutput = true, RedirectStandardError = true, RedirectStandardInput = true,
                WorkingDirectory = Path.GetDirectoryName(corePath)!
            };
            psi.ArgumentList.Add("run");
            psi.ArgumentList.Add("-c");
            psi.ArgumentList.Add("stdin");

            var proc = Process.Start(psi) ?? throw new Exception("Could not start sing-box.");
            lock (_gate) { _process = proc; _startedAt = DateTimeOffset.UtcNow; _controllerPort = ctrlPort; _controllerSecret = controllerSecret; }
            _cts = new CancellationTokenSource();
            await proc.StandardInput.WriteAsync(config);
            proc.StandardInput.Close();
            var ct = _cts.Token;

            _ = Task.Run(() => ReadStreamAsync(proc.StandardOutput, "info", ct), ct);
            _ = Task.Run(() => ReadStreamAsync(proc.StandardError, "warn", ct), ct);
            _ = Task.Run(() => WatchAsync(proc, ct), ct);
            _ = Task.Run(() => TrafficLoopAsync(ctrlPort, controllerSecret, ct), ct);

            // Wait for the inbound socket; spawning a process alone is not readiness.
            var until = DateTime.UtcNow.AddSeconds(10);
            var open = false;
            while (DateTime.UtcNow < until)
            {
                if (proc.HasExited) throw new Exception("The tunnel core exited before it was ready.");
                try { using var socket = new TcpClient(); await socket.ConnectAsync("127.0.0.1", s.MixedPort).WaitAsync(TimeSpan.FromMilliseconds(250)); open = true; break; }
                catch (SocketException) { await Task.Delay(150); }
                catch (TimeoutException) { await Task.Delay(150); }
            }
            if (!open) throw new Exception("Timed out waiting for the local proxy.");

            // The mixed port coming up proves the *proxy* is listening; in full-tunnel mode
            // the point of the connection is the adapter and its default route, and those
            // are configured in a later start stage (the core logs "started at <name>"
            // only after both). Reporting "connected" while the adapter is still missing
            // is exactly the failure the user saw: everything looked fine and nothing was
            // routed. Wait for the adapter to be up, and say so if it never appears.
            if (s.TunEnabled)
            {
                var tunUntil = DateTime.UtcNow.AddSeconds(10);
                while (DateTime.UtcNow < tunUntil)
                {
                    if (proc.HasExited) throw new Exception("The tunnel core exited while the tunnel adapter was starting.");
                    if (TunAdapterReady()) return true;
                    await Task.Delay(150);
                }
                throw new Exception($"The tunnel adapter \"{CoreConfig.TunInterfaceName}\" did not come up. " +
                                    "Another VPN client or a leftover adapter may be holding it; run Repair, then connect again.");
            }
            return true;
        }
        catch (Exception ex)
        {
            Stop();
            Emit("error", "Could not start the tunnel core: " + ex.Message);
            return false;
        }
    }

    // Update the pass on the authenticated loopback controller without killing
    // the core, so established streams are not interrupted by our refresh.
    public async Task RotatePassAsync(string pass, CancellationToken ct)
    {
        Process process; int port; string secret;
        lock (_gate)
        {
            if (_process is null || _process.HasExited || _controllerSecret is null) throw new IOException("Tunnel core is not running.");
            process = _process; port = _controllerPort; secret = _controllerSecret;
        }
        using var request = new HttpRequestMessage(HttpMethod.Post, $"http://127.0.0.1:{port}/foxify/proxy-pass");
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", secret);
        request.Content = new StringContent(JsonSerializer.Serialize(new { token = pass }), Encoding.UTF8, "application/json");
        using var response = await ControlClient.SendAsync(request, ct).ConfigureAwait(false);
        response.EnsureSuccessStatusCode();
        ct.ThrowIfCancellationRequested();
        lock (_gate)
        {
            if (!ReferenceEquals(_process, process) || process.HasExited) throw new IOException("Tunnel core changed during pass rotation.");
        }
    }

    private async Task ReadStreamAsync(StreamReader reader, string level, CancellationToken ct)
    {
        try
        {
            while (!ct.IsCancellationRequested)
            {
                var line = await reader.ReadLineAsync(ct);
                if (line is null) break;
                Emit(LogSeverity.FromCoreLine(line), line);
            }
        }
        catch { }
    }

    private async Task WatchAsync(Process proc, CancellationToken ct)
    {
        try
        {
            await proc.WaitForExitAsync(ct);
            lock (_gate) { if (ct.IsCancellationRequested || !ReferenceEquals(_process, proc)) return; }
            Exited?.Invoke("The tunnel core stopped unexpectedly.");
        }
        catch (OperationCanceledException) { }
        catch { }
    }

    private async Task<(long up, long down)> ReadTotalsAsync(int port, string secret, CancellationToken ct)
    {
        using var request = new HttpRequestMessage(HttpMethod.Get, $"http://127.0.0.1:{port}/connections");
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", secret);
        using var response = await ControlClient.SendAsync(request, ct).ConfigureAwait(false);
        response.EnsureSuccessStatusCode();
        using var stream = await response.Content.ReadAsStreamAsync(ct).ConfigureAwait(false);
        using var json = await JsonDocument.ParseAsync(stream, cancellationToken: ct).ConfigureAwait(false);
        var root = json.RootElement;
        if (!root.TryGetProperty("uploadTotal", out var up) || !up.TryGetInt64(out var u) ||
            !root.TryGetProperty("downloadTotal", out var down) || !down.TryGetInt64(out var d) || u < 0 || d < 0)
            throw new IOException("Invalid core traffic counters.");
        return (u, d);
    }
    private async Task TrafficLoopAsync(int port, string secret, CancellationToken ct)
    {
        Process? proc; lock (_gate) proc = _process;
        long oldUp = 0, oldDown = 0; var watch = Stopwatch.StartNew(); double lastTime = 0;
        while (!ct.IsCancellationRequested)
        {
            try
            {
                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct); timeout.CancelAfter(TimeSpan.FromMilliseconds(900));
                var (up, down) = await ReadTotalsAsync(port, secret, timeout.Token).ConfigureAwait(false);
                var now = watch.Elapsed.TotalSeconds; var elapsed = Math.Max(0.001, now - lastTime);
                var tx = lastTime > 0 ? (long)(Math.Max(0, up - oldUp) / elapsed) : 0;
                var rx = lastTime > 0 ? (long)(Math.Max(0, down - oldDown) / elapsed) : 0;
                oldUp = up; oldDown = down; lastTime = now;
                lock (_gate)
                {
                    if (ct.IsCancellationRequested || proc is null || !ReferenceEquals(_process, proc)) return;
                    Traffic?.Invoke(new TrafficSnapshot { RxRate = rx, TxRate = tx, ConnectedSeconds = ConnectedSeconds, TotalUpload = up, TotalDownload = down });
                }
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested) { return; }
            catch { /* Counter service can recover independently of tunnel. */ }
            try { await Task.Delay(1000, ct).ConfigureAwait(false); } catch (OperationCanceledException) { return; }
        }
    }
    public void Stop()
    {
        try { _cts?.Cancel(); } catch { }
        Process? proc; int port; string? secret;
        lock (_gate) { proc = _process; port = _controllerPort; secret = _controllerSecret; }
        if (proc is null) return;
        if (secret is not null)
        {
            try
            {
                using var timeout = new CancellationTokenSource(TimeSpan.FromMilliseconds(350));
                var (up, down) = ReadTotalsAsync(port, secret, timeout.Token).GetAwaiter().GetResult();
                lock (_gate) if (ReferenceEquals(_process, proc))
                    Traffic?.Invoke(new TrafficSnapshot { ConnectedSeconds = ConnectedSeconds, TotalUpload = up, TotalDownload = down });
            }
            catch { }
        }
        lock (_gate) { if (!ReferenceEquals(_process, proc)) return; _process = null; _controllerPort = 0; _controllerSecret = null; }
        try { if (!proc.HasExited) { proc.Kill(true); proc.WaitForExit(3000); } } catch { }
        try { proc.Dispose(); } catch { }
    }

    private static int FreePort()
    {
        var listener = new TcpListener(System.Net.IPAddress.Loopback, 0);
        listener.Start();
        var port = ((System.Net.IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        return port;
    }
}
