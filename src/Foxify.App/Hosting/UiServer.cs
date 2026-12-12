using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace Foxify.UI.Hosting;

/// <summary>
/// Serves the embedded UI to the WebView over a loopback-only TcpListener.
/// No files are written to disk, nothing is exposed beyond 127.0.0.1, and every
/// request must carry the per-session path token so another local process cannot
/// read the interface. A tiny HTTP/1.1 responder is used on purpose: HttpListener
/// needs a URL reservation on Windows, TcpListener does not.
/// </summary>
internal sealed class UiServer : IDisposable
{
    private readonly TcpListener _listener;
    private readonly CancellationTokenSource _cts = new();
    private readonly Assembly _assembly = typeof(UiServer).Assembly;
    private readonly Dictionary<string, string> _roots;
    public string Token { get; }
    public int Port { get; private set; }

    /// <param name="assetRoots">URL prefix (no slashes, e.g. "flags") to embedded folder name.</param>
    public UiServer(Dictionary<string, string> assetRoots)
    {
        _roots = assetRoots;
        Token = Convert.ToHexString(System.Security.Cryptography.RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();
        _listener = new TcpListener(IPAddress.Loopback, 0);
        _listener.Start();
        Port = ((IPEndPoint)_listener.LocalEndpoint).Port;
        _ = Task.Run(AcceptLoopAsync);
    }

    public Uri StartUri => new($"http://127.0.0.1:{Port}/{Token}/index.html");

    private async Task AcceptLoopAsync()
    {
        var ct = _cts.Token;
        while (!ct.IsCancellationRequested)
        {
            TcpClient client;
            try { client = await _listener.AcceptTcpClientAsync(ct).ConfigureAwait(false); }
            catch (OperationCanceledException) { return; }
            catch (SocketException) { return; }
            _ = Task.Run(() => HandleAsync(client, ct), ct);
        }
    }

    private async Task HandleAsync(TcpClient client, CancellationToken ct)
    {
        using (client)
        {
            try
            {
                using var stream = client.GetStream();
                using var reader = new StreamReader(stream, Encoding.ASCII, false, 4096, leaveOpen: true);
                var requestLine = await reader.ReadLineAsync(ct).ConfigureAwait(false);
                if (string.IsNullOrWhiteSpace(requestLine)) return;

                // Drain headers (we only need the request line for GET).
                while (true)
                {
                    var line = await reader.ReadLineAsync(ct).ConfigureAwait(false);
                    if (string.IsNullOrEmpty(line)) break;
                }

                var parts = requestLine.Split(' ');
                if (parts.Length < 2 || !parts[0].Equals("GET", StringComparison.OrdinalIgnoreCase))
                {
                    await WriteStatusAsync(stream, 405, "Method Not Allowed").ConfigureAwait(false);
                    return;
                }

                var path = parts[1];
                var query = path.IndexOf('?');
                if (query >= 0) path = path[..query];

                var prefix = "/" + Token + "/";
                if (!path.StartsWith(prefix, StringComparison.Ordinal))
                {
                    await WriteStatusAsync(stream, 403, "Forbidden").ConfigureAwait(false);
                    return;
                }

                var relative = path[prefix.Length..];
                if (relative.Length == 0 || relative.EndsWith('/')) relative += "index.html";

                var resolved = Resolve(relative);
                if (resolved is null)
                {
                    await WriteStatusAsync(stream, 404, "Not Found").ConfigureAwait(false);
                    return;
                }

                using var content = resolved.Value.stream;
                var length = content.Length;
                var header = $"HTTP/1.1 200 OK\r\nContent-Type: {resolved.Value.mime}\r\nContent-Length: {length}\r\n" +
                             "Cache-Control: no-cache\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n";
                var headerBytes = Encoding.ASCII.GetBytes(header);
                await stream.WriteAsync(headerBytes, ct).ConfigureAwait(false);
                await content.CopyToAsync(stream, ct).ConfigureAwait(false);
                await stream.FlushAsync(ct).ConfigureAwait(false);
            }
            catch (Exception)
            {
                // A closed client or a cancelled request is not an application error.
            }
        }
    }

    private (Stream stream, string mime)? Resolve(string relative)
    {
        // Reject traversal, absolute paths and odd characters up front.
        if (relative.Contains("..") || relative.StartsWith('/') || relative.Contains('\0')) return null;
        relative = relative.Replace('\\', '/');

        var segments = relative.Split('/', StringSplitOptions.RemoveEmptyEntries);
        if (segments.Length == 0) return null;

        string resourceName;
        if (segments.Length == 1)
        {
            resourceName = "ui.src." + segments[0];
        }
        else if (_roots.TryGetValue(segments[0], out var folder))
        {
            resourceName = folder.Replace('/', '.') + "." + string.Join('.', segments[1..]);
        }
        else
        {
            return null;
        }

        // LogicalName uses the platform path separator, so normalise both forms.
        resourceName = resourceName.Replace('\\', '.').Replace('/', '.').Replace("..", ".");
        var stream = _assembly.GetManifestResourceStream(resourceName);
        if (stream is null) return null;
        return (stream, MimeFor(relative));
    }

    private static string MimeFor(string path)
    {
        var ext = Path.GetExtension(path).ToLowerInvariant();
        return ext switch
        {
            ".html" => "text/html; charset=utf-8",
            ".css" => "text/css; charset=utf-8",
            ".js" => "text/javascript; charset=utf-8",
            ".json" => "application/json; charset=utf-8",
            ".png" => "image/png",
            ".ico" => "image/x-icon",
            ".svg" => "image/svg+xml",
            ".ttf" => "font/ttf",
            ".woff2" => "font/woff2",
            _ => "application/octet-stream"
        };
    }

    private static async Task WriteStatusAsync(Stream stream, int code, string reason)
    {
        var body = Encoding.ASCII.GetBytes(reason);
        var header = $"HTTP/1.1 {code} {reason}\r\nContent-Type: text/plain\r\nContent-Length: {body.Length}\r\nConnection: close\r\n\r\n";
        await stream.WriteAsync(Encoding.ASCII.GetBytes(header)).ConfigureAwait(false);
        await stream.WriteAsync(body).ConfigureAwait(false);
        await stream.FlushAsync().ConfigureAwait(false);
    }

    public void Dispose()
    {
        try { _cts.Cancel(); } catch { }
        try { _listener.Stop(); } catch { }
        _cts.Dispose();
    }
}
