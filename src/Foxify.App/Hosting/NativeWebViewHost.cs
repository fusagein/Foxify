using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Platform;
using Avalonia.Threading;

namespace Foxify.UI.Hosting;

/// <summary>
/// Thin wrapper over the Avalonia NativeWebView. It owns the WebView2 instance,
/// forwards JSON envelopes both ways, and lets the page start window drags
/// (WebView2 does not support CSS app-region dragging).
/// </summary>
internal sealed class NativeWebViewHost : IDisposable
{
    private readonly NativeWebView _view;
    private bool _ready;

    public Control Control => _view;
    public event Func<string, Task>? MessageReceived;

    public NativeWebViewHost(Window owner)
    {
        _view = new NativeWebView
        {
            Background = new Avalonia.Media.SolidColorBrush(Avalonia.Media.Color.Parse("#090807")),
            AdapterPreference = new[] { WebViewAdapterType.WebView2 }
        };
        _view.EnvironmentRequested += (_, e) => e.EnableDevTools = false;
        _view.NewWindowRequested += (_, e) => e.Handled = true;
        _view.NavigationCompleted += (_, _) => _ready = true;
        _view.WebMessageReceived += (_, e) => OnMessage(e.Body);
    }

    private void OnMessage(string? body)
    {
        if (string.IsNullOrWhiteSpace(body)) return;

        // The page's bootstrap script arrives as a bare __foxifyBridge(<marker>)
        // message. The marker is only a sanity check; it is not a secret.
        var built = body.Trim();
        if (built.Contains("__foxifyBridge", StringComparison.Ordinal))
        {
            InjectShim();
            return;
        }

        var handler = MessageReceived;
        if (handler is null) return;
        _ = handler(body);
    }

    /// <summary>
    /// Defines window.foxify inside the page. The page cannot call back into .NET
    /// directly, so it queues envelopes here and this shim hands them over with
    /// postMessage; replies arrive through window.__foxify.emit/resolve.
    /// </summary>
    private void InjectShim()
    {
        const string shim = """
        (function () {
          if (window.foxify) return;
          var pending = new Map();
          var seq = 0;
          var handlers = Object.create(null);

          function send(envelope) {
            window.chrome.webview.postMessage(JSON.stringify(envelope));
          }

          window.foxify = {
            invoke: function (action, payload) {
              return new Promise(function (resolve, reject) {
                var id = "r" + (++seq);
                pending.set(id, { resolve: resolve, reject: reject });
                send({ id: id, action: action, payload: payload || {} });
                setTimeout(function () {
                  if (pending.has(id)) {
                    pending.delete(id);
                    reject(new Error("The desktop host did not answer."));
                  }
                }, 120000);
              });
            },
            on: function (channel, handler) {
              (handlers[channel] = handlers[channel] || []).push(handler);
            },
            drag: function () { send({ action: "window.dragStart", payload: {} }); }
          };

          window.__foxify = {
            emit: function (envelope) {
              (handlers[envelope.channel] || []).forEach(function (h) {
                try { h(envelope.payload); } catch (e) { console.error(e); }
              });
            },
            resolve: function (reply) {
              var entry = reply && pending.get(reply.id);
              if (!entry) return;
              pending.delete(reply.id);
              if (reply.error) entry.reject(new Error(reply.error));
              else entry.resolve(reply.value);
            }
          };

          try { window.chrome.webview.postMessage("__foxifyBridge:ready"); } catch (e) {}
        })();
        """;
        Run(shim);
        Debug.WriteLine("UI bridge injected");
    }

    public void Navigate(Uri uri, string dataDir)
    {
        // WebView2 needs a writable profile folder; keep it inside the app's data directory.
        try
        {
            var profile = Path.Combine(dataDir, "webview");
            Directory.CreateDirectory(profile);
            if (_view.AdapterInfo is { } info)
                Debug.WriteLine("WebView adapter: " + info);
        }
        catch (Exception ex) { Debug.WriteLine(ex); }
        _view.Source = uri;
    }

    /// <summary>Called when the page's title strip is dragged.</summary>
    public void DragFromPage() => DragWindow();

    /// <summary>Sends an event envelope to the page.</summary>
    public void Push(string envelopeJson)
    {
        if (!_ready) return;
        var literal = JsonSerializer.Serialize(envelopeJson);
        Run($"window.__foxify && window.__foxify.emit(JSON.parse({literal}))");
    }

    /// <summary>Completes the pending promise created by the page.</summary>
    public void Reply(string replyJson)
    {
        var literal = JsonSerializer.Serialize(replyJson);
        Run($"window.__foxify && window.__foxify.resolve(JSON.parse({literal}))");
    }

    private void Run(string script)
    {
        try
        {
            Dispatcher.UIThread.Post(() => _ = _view.InvokeScript(script));
        }
        catch (Exception)
        {
            // A page that is navigating or gone simply misses the update.
        }
    }

    private void DragWindow()
    {
        Dispatcher.UIThread.Post(() =>
        {
            try
            {
                var handle = TopLevel.GetTopLevel(_view)?.TryGetPlatformHandle()?.Handle ?? IntPtr.Zero;
                if (handle == IntPtr.Zero) return;
                ReleaseCapture();
                SendMessage(handle, WM_NCLBUTTONDOWN, (IntPtr)HTCAPTION, IntPtr.Zero);
            }
            catch (Exception)
            {
                // Dragging is a convenience; failure must never break the session.
            }
        });
    }

    private const int WM_NCLBUTTONDOWN = 0xA1;
    private const int HTCAPTION = 0x2;

    [DllImport("user32.dll")]
    private static extern bool ReleaseCapture();

    [DllImport("user32.dll", CharSet = CharSet.Auto)]
    private static extern IntPtr SendMessage(IntPtr hWnd, int msg, IntPtr wParam, IntPtr lParam);

    public void Dispose()
    {
        // NativeWebView tears itself down with its window; nothing to release here.
    }
}
