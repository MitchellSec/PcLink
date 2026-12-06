using PCLink.Agent.Services;
using Xunit;

namespace PCLink.Tests.Agent;

/// <summary>0.9.9: what the PC tells its owner about Tailscale and the lock screen.</summary>
public sealed class PcFactsTests
{
    private const string Running = """
        {"Version":"1.106.4","BackendState":"Running","TailscaleIPs":["100.75.29.34","fd7a:115c:a1e0::a901:1def"],
         "Self":{"HostName":"Mit","UserID":6732177727362266,"TailscaleIPs":["fd7a:115c:a1e0::a901:1def","100.75.29.34"]},
         "User":{"6732177727362266":{"ID":6732177727362266,"LoginName":"owner@example.com"}},
         "CurrentTailnet":{"Name":"owner@example.com","MagicDNSSuffix":"tail730c66.ts.net"}}
        """;

    [Fact]
    public void RunningTailscaleGivesIpv4AccountAndTailnet()
    {
        var t = WindowsPcFacts.ParseStatus(Running);
        Assert.NotNull(t);
        Assert.Equal("RUNNING", t!.State);
        Assert.Equal("100.75.29.34", t.Ip);
        Assert.Equal("owner@example.com", t.Account);
        Assert.Equal("owner@example.com", t.Tailnet);
    }

    [Theory]
    [InlineData("Stopped", "STOPPED")]
    [InlineData("NeedsLogin", "NEEDS_LOGIN")]
    [InlineData("NeedsMachineAuth", "NEEDS_LOGIN")]
    public void OtherStatesHaveNoAddress(string backend, string expected)
    {
        var t = WindowsPcFacts.ParseStatus(Running.Replace("\"Running\"", $"\"{backend}\""));
        Assert.Equal(expected, t!.State);
        Assert.Null(t.Ip);
    }

    [Theory]
    [InlineData("{\"BackendState\":\"Starting\"}")]
    [InlineData("{\"BackendState\":\"NoState\"}")]
    [InlineData("not json")]
    [InlineData("{}")]
    public void UnknownOrBrokenStatusSaysNothing(string json) => Assert.Null(WindowsPcFacts.ParseStatus(json));

    [Fact]
    public void ThisSessionIsNotLockedWhileTestsRun() =>
        // The tests run in a signed-in, unlocked session (a CI runner without one would answer null).
        Assert.Equal(false, new WindowsPcFacts().Locked());
}
