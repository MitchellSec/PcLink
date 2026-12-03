namespace PCLink.Hardware;

/// <summary>
/// Sampling cadence: the active interval (2 s) while anyone is watching, otherwise the idle interval (60 s).
/// <see cref="WaitAsync"/> wakes early when watchers appear so a new viewer sees data immediately.
/// </summary>
public sealed class AdaptiveInterval(TimeSpan active, TimeSpan idle)
{
    private readonly Lock _lock = new();
    private readonly Dictionary<string, DateTimeOffset?> _watchers = new();
    private TaskCompletionSource _changed = new(TaskCreationOptions.RunContinuationsAsynchronously);

    public TimeSpan Active { get; } = active;
    public TimeSpan Idle { get; } = idle;

    /// <summary>Registers a watcher. <paramref name="lease"/> = null means until removed.</summary>
    public void SetWatcher(string source, TimeSpan? lease = null, DateTimeOffset? now = null)
    {
        lock (_lock)
        {
            bool wasActive = IsActiveLocked(now ?? DateTimeOffset.UtcNow);
            _watchers[source] = lease is null ? null : (now ?? DateTimeOffset.UtcNow) + lease.Value;
            if (!wasActive) Signal();
        }
    }

    public void RemoveWatcher(string source)
    {
        lock (_lock) { if (_watchers.Remove(source)) Signal(); }
    }

    public bool IsActive(DateTimeOffset? now = null)
    {
        lock (_lock) return IsActiveLocked(now ?? DateTimeOffset.UtcNow);
    }

    public bool HasWatcher(string source, DateTimeOffset? now = null)
    {
        lock (_lock) return _watchers.TryGetValue(source, out var exp) && (exp is null || exp > (now ?? DateTimeOffset.UtcNow));
    }

    public TimeSpan Current(DateTimeOffset? now = null) => IsActive(now) ? Active : Idle;

    public async Task WaitAsync(CancellationToken ct)
    {
        Task changed;
        lock (_lock) changed = _changed.Task;
        await Task.WhenAny(Task.Delay(Current(), ct), changed).ConfigureAwait(false);
        ct.ThrowIfCancellationRequested();
    }

    private bool IsActiveLocked(DateTimeOffset now)
    {
        foreach (var k in _watchers.Where(kv => kv.Value is { } e && e <= now).Select(kv => kv.Key).ToList()) _watchers.Remove(k);
        return _watchers.Count > 0;
    }

    private void Signal()
    {
        var old = _changed;
        _changed = new(TaskCreationOptions.RunContinuationsAsynchronously);
        old.TrySetResult();
    }
}
