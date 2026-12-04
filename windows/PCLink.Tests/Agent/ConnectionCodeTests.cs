using System.Net;
using PCLink.Core.Protocol;

namespace PCLink.Tests.Agent;

/// <summary>Vectors shared with the Android decoder (ConnectionCodeTest.kt): both must agree byte for byte.</summary>
public sealed class ConnectionCodeTests
{
    [Theory]
    [InlineData("192.168.1.20", "DW67B-Z5ABC-D2345")]
    [InlineData("10.0.2.2", "AF5XX-M2ABC-D2345")]
    [InlineData("100.101.102.103", "B645R-E3ABC-D2345")]
    [InlineData("255.255.255.255", "E5AW8-3DABC-D2345")]
    [InlineData("0.0.0.0", "AAAAA-AAABC-D2345")]
    public void EncodesAndDecodesKnownVectors(string ip, string expected)
    {
        Assert.Equal(expected, ConnectionCode.Encode(IPAddress.Parse(ip), "ABCD2345"));
        Assert.True(ConnectionCode.TryDecode(expected, out var address, out var code));
        Assert.Equal(IPAddress.Parse(ip), address);
        Assert.Equal("ABCD2345", code);
    }

    [Theory]
    [InlineData("dw67b z5abc d2345")]
    [InlineData("DW67BZ5ABCD2345")]
    [InlineData(" dw67b-z5abc-d2345 ")]
    public void DecodingIgnoresCaseSpacesAndDashes(string typed)
    {
        Assert.True(ConnectionCode.TryDecode(typed, out var address, out var code));
        Assert.Equal(IPAddress.Parse("192.168.1.20"), address);
        Assert.Equal("ABCD2345", code);
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("DW67B-Z5ABC-D234")]       // too short
    [InlineData("DW67B-Z5ABC-D23456")]     // too long
    [InlineData("DW67B-Z5ABC-D2341")]      // '1' is not in the alphabet
    [InlineData("99999-99ABC-D2345")]      // address part above 2^32 - 1
    public void RejectsMalformedCodes(string? typed)
    {
        Assert.False(ConnectionCode.TryDecode(typed, out _, out _));
    }

    [Fact]
    public void RejectsIpv6AndBadCodes()
    {
        Assert.Throws<ArgumentException>(() => ConnectionCode.Encode(IPAddress.IPv6Loopback, "ABCD2345"));
        Assert.Throws<ArgumentException>(() => ConnectionCode.Encode(IPAddress.Loopback, "ABCD234"));
        Assert.Throws<ArgumentException>(() => ConnectionCode.Encode(IPAddress.Loopback, "ABCD2341"));
    }
}
