using System;
using System.Threading;

namespace Foxify.Engine;

/// <summary>Bounds dispatcher backlog when backend emits many state/log events.</summary>
public sealed class UiUpdateCoalescer
{
    private readonly Action<Action> _post;
    private readonly Action _update;
    private int _scheduled;
    public UiUpdateCoalescer(Action<Action> post, Action update) { _post = post; _update = update; }
    public void Request()
    {
        if (Interlocked.Exchange(ref _scheduled, 1) != 0) return;
        try { _post(Drain); }
        catch { Interlocked.Exchange(ref _scheduled, 0); throw; }
    }
    private void Drain()
    {
        Interlocked.Exchange(ref _scheduled, 0);
        _update();
    }
}
