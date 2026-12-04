using System.Net;
using System.Text;
using System.Text.Json;
using Microsoft.Extensions.Logging.Abstractions;
using PCLink.Agent.Services;

namespace PCLink.Tests.Agent;

public class StatusPageServerTests
{
    private const string Token = "abc123";
    private static readonly LocalAddress Lan = new(IPAddress.Parse("192.168.1.20"), false);

    private static (StatusPageServer Server, AgentState State) Create()
    {
        var state = new AgentState();
        var server = new StatusPageServer(state, NullLogger<StatusPageServer>.Instance, () => [Lan], Token) { Port = 50123 };
        return (server, state);
    }

    [Fact]
    public void Serves_page_assets_under_the_token()
    {
        var (server, _) = Create();
        var page = server.Respond("GET", "/abc123/", "127.0.0.1:50123");
        Assert.Equal(200, page.Status);
        Assert.StartsWith("text/html", page.ContentType);
        Assert.Contains("page.js", Encoding.UTF8.GetString(page.Body));
        Assert.Equal(200, server.Respond("GET", "/abc123/page.css", "127.0.0.1:50123").Status);
        Assert.Equal(200, server.Respond("GET", "/abc123/page.js", "127.0.0.1:50123").Status);
        Assert.Equal("image/png", server.Respond("GET", "/abc123/icon.png", "127.0.0.1:50123").ContentType);
    }

    [Theory]
    [InlineData("GET", "/", "127.0.0.1:50123", 404)]               // no token
    [InlineData("GET", "/abc124/", "127.0.0.1:50123", 404)]        // wrong token
    [InlineData("GET", "/abc123/../x", "127.0.0.1:50123", 404)]
    [InlineData("GET", "/abc123/", "evil.example:50123", 400)]     // DNS rebinding
    [InlineData("GET", "/abc123/", "localhost:50123", 400)]
    [InlineData("GET", "/abc123/", null, 400)]
    [InlineData("POST", "/abc123/state", "127.0.0.1:50123", 405)]
    public void Rejects_other_requests(string method, string target, string? host, int status)
    {
        var (server, _) = Create();
        Assert.Equal(status, server.Respond(method, target, host).Status);
    }

    [Fact]
    public void State_has_the_connection_code_for_each_address()
    {
        var (server, state) = Create();
        state.ConnectionState = ConnectionStates.Pairing;
        state.Code = new CurrentCode("ABCD2345", DateTimeOffset.UtcNow.AddMinutes(5), "AAAA-BBBB", Paired: false);
        var r = server.Respond("GET", "/abc123/state?x=1", "127.0.0.1:50123");
        Assert.Equal(200, r.Status);
        using var json = JsonDocument.Parse(r.Body);
        var root = json.RootElement;
        Assert.Equal("PAIRING", root.GetProperty("state").GetString());
        Assert.False(root.GetProperty("paired").GetBoolean());
        Assert.Equal("AAAA-BBBB", root.GetProperty("fingerprint").GetString());
        var code = root.GetProperty("codes")[0];
        Assert.Equal("DW67B-Z5ABC-D2345", code.GetProperty("code").GetString());
        Assert.Equal("192.168.1.20", code.GetProperty("address").GetString());
    }

    [Fact]
    public void Expired_code_is_not_shown()
    {
        var state = new AgentState { Code = new CurrentCode("ABCD2345", DateTimeOffset.UtcNow.AddSeconds(-1), "F", Paired: true) };
        var page = StatusPageServer.BuildState(state, [Lan], "PC", DateTimeOffset.UtcNow);
        Assert.Empty(page.Codes);
        Assert.Null(page.ExpiresAt);
    }

    [Fact]
    public void Parses_request_line_and_host()
    {
        var (method, target, host) = StatusPageServer.ParseRequest("GET /abc123/state HTTP/1.1\r\nhost: 127.0.0.1:5\r\nAccept: */*\r\n\r\n");
        Assert.Equal(("GET", "/abc123/state", "127.0.0.1:5"), (method, target, host));
    }
}
