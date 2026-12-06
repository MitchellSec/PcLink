using PCLink.Agent.Services;
using Xunit;

namespace PCLink.Tests.Agent;

/// <summary>0.9.9: what the PC tells its owner about Tailscale and the lock screen.</summary>
public sealed class PcFactsTests
{
    private const string Running = """
        {"Version":"1.106.4","BackendState":"Running","TailscaleIPs":["100.64.0.10","fd7a:115c:a1e0::a901:1def"],
         "Self":{"HostName":"pc","UserID":1234567890,"TailscaleIPs":["fd7a:115c:a1e0::a901:1def","100.64.0.10"]},
         "User":{"1234567890":{"ID":1234567890,"LoginName":"owner@example.com"}},
         "CurrentTailnet":{"Name":"owner@example.com","MagicDNSSuffix":"tail0000.ts.net"}}
        """;

    [Fact]
    public void RunningTailscaleGivesIpv4ButNeverTheAccount()
    {
        var t = WindowsPcFacts.ParseStatus(Running);
        Assert.NotNull(t);
        Assert.Equal("RUNNING", t!.State);
        Assert.Equal("100.64.0.10", t.Ip);
        Assert.Null(t.Account);
        Assert.Null(t.Tailnet);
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
