using PCLink.Agent.Services;
using Xunit;

namespace PCLink.Tests.Agent;

public sealed class StatusPageWindowTests
{
    /// <summary>1.0.1: the page shows connection codes, so no synced browser extension may run in its window.</summary>
    [Fact]
    public void PageWindowRunsWithoutExtensionsOrSync()
    {
        string[] args = StatusPageWindow.EdgeArguments("http://127.0.0.1:1/t/", @"C:\p");
        Assert.Contains("--disable-extensions", args);
        Assert.Contains("--disable-sync", args);
        Assert.Contains(@"--user-data-dir=C:\p", args);
        Assert.Contains("--app=http://127.0.0.1:1/t/", args);
    }

    [Theory]
    [InlineData(null, true, true)]
    [InlineData("phone", false, true)] // started with Windows
    [InlineData("0", false, false)]
    public void ThePageOpensByItselfOnlyWhenItShould(string? setting, bool atStart, bool forPhone)
    {
        Assert.Equal(atStart, StatusPageServer.OpensAtStart(setting));
        Assert.Equal(forPhone, StatusPageServer.OpensForPhone(setting));
    }
}
