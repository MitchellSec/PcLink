namespace PCLink.Security;

/// <summary>Thread-safe set of recently seen ids with a TTL, used to reject replayed commands.</summary>
public sealed class ReplayCache(TimeSpan ttl, int maxEntries = 10_000)
{
    private readonly Dictionary<string, DateTimeOffset> _seen = new(StringComparer.Ordinal);
    private readonly Lock _lock = new();

    /// <summary>Returns true if the id was not seen within the TTL (and records it); false on replay.</summary>
    public bool TryAdd(string id, DateTimeOffset now)
    {
        lock (_lock)
        {
            if (_seen.Count >= maxEntries / 2) Prune(now);
            if (_seen.TryGetValue(id, out var at) && now - at < ttl) return false;
            if (_seen.Count >= maxEntries) return false; // fail closed under flooding
            _seen[id] = now;
            return true;
        }
    }

    private void Prune(DateTimeOffset now)
    {
        foreach (var k in _seen.Where(kv => now - kv.Value >= ttl).Select(kv => kv.Key).ToList()) _seen.Remove(k);
    }
}
