using PCLink.Security;

namespace PCLink.Tests.Security;

public class ReplayCacheTests
{
    private static readonly DateTimeOffset T0 = new(2026, 12, 3, 12, 0, 0, TimeSpan.Zero);

    [Fact]
    public void FirstSeenIsAccepted_RepeatWithinTtlIsRejected()
    {
        var cache = new ReplayCache(TimeSpan.FromMinutes(1));
        Assert.True(cache.TryAdd("a", T0));
        Assert.False(cache.TryAdd("a", T0.AddSeconds(59)));
        Assert.True(cache.TryAdd("b", T0));
    }

    [Fact]
    public void IdIsAcceptedAgainAfterTtl()
    {
        var cache = new ReplayCache(TimeSpan.FromMinutes(1));
        Assert.True(cache.TryAdd("a", T0));
        Assert.True(cache.TryAdd("a", T0.AddMinutes(1)));
    }

    [Fact]
    public void IdsAreCaseSensitive()
    {
        var cache = new ReplayCache(TimeSpan.FromMinutes(1));
        Assert.True(cache.TryAdd("abc", T0));
        Assert.True(cache.TryAdd("ABC", T0));
    }

    [Fact]
    public void FailsClosedWhenFullOfLiveEntries()
    {
        var cache = new ReplayCache(TimeSpan.FromMinutes(1), maxEntries: 4);
        for (int i = 0; i < 4; i++) Assert.True(cache.TryAdd("id" + i, T0));
        Assert.False(cache.TryAdd("new", T0.AddSeconds(1)));
    }

    [Fact]
    public void PrunesExpiredEntriesToMakeRoom()
    {
        var cache = new ReplayCache(TimeSpan.FromMinutes(1), maxEntries: 4);
        for (int i = 0; i < 4; i++) Assert.True(cache.TryAdd("id" + i, T0));
        Assert.True(cache.TryAdd("new", T0.AddMinutes(2)));
    }

    [Fact]
    public async Task ConcurrentDuplicatesAreAcceptedExactlyOnce()
    {
        var cache = new ReplayCache(TimeSpan.FromMinutes(1));
        var results = await Task.WhenAll(Enumerable.Range(0, 64).Select(_ => Task.Run(() => cache.TryAdd("same", T0))));
        Assert.Equal(1, results.Count(r => r));
    }
}
