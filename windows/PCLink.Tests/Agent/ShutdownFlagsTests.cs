using PCLink.Agent.Services;
using Xunit;

namespace PCLink.Tests.Agent;

/// <summary>0.9.8: a shutdown from the phone behaves like Start → Shut down (fast startup when Windows has it on).</summary>
public sealed class ShutdownFlagsTests
{
    private const uint Restart = 0x4, PowerOff = 0x8, GraceOverride = 0x20, RestartApps = 0x80, Hybrid = 0x200, ForceOthers = 0x1, ForceSelf = 0x2;

    [Fact]
    public void ShutdownUsesFastStartupWhenWindowsHasItOn() =>
        Assert.Equal(PowerOff | Hybrid | GraceOverride, WindowsPowerActions.ShutdownFlags(restart: false, fastStartup: true));

    [Fact]
    public void ShutdownIsFullWhenFastStartupIsOff() =>
        Assert.Equal(PowerOff | GraceOverride, WindowsPowerActions.ShutdownFlags(restart: false, fastStartup: false));

    [Fact]
    public void RestartIsAlwaysFull() =>
        Assert.Equal(Restart | RestartApps | GraceOverride, WindowsPowerActions.ShutdownFlags(restart: true, fastStartup: true));

    [Theory]
    [InlineData(false, false)]
    [InlineData(false, true)]
    [InlineData(true, true)]
    public void NeverForcesAppsClosed(bool restart, bool fast) =>
        Assert.Equal(0u, WindowsPowerActions.ShutdownFlags(restart, fast) & (ForceOthers | ForceSelf));
}
