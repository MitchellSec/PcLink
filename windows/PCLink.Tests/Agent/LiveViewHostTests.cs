using System.Collections.Concurrent;
using System.Net;
using Microsoft.Extensions.Logging.Abstractions;
using PCLink.Agent.Commands;
using PCLink.Agent.Services;
using PCLink.Core.Config;
using PCLink.Core.Protocol;
using Xunit;

namespace PCLink.Tests.Agent;

internal sealed class FakeFrameSink : ILiveFrameSink
{
    public readonly ConcurrentQueue<(string Session, int Width)> Frames = new();
    public Exception? Throws;
    public Task UploadAsync(string sessionId, CapturedImage frame, CancellationToken ct)
    {
        if (Throws is not null) throw Throws;
        Frames.Enqueue((sessionId, frame.Width));
        return Task.Delay(10, ct);
    }
}

public sealed class LiveViewHostTests : IDisposable
{
    private const string User = "8d3f2a10-55b2-4c3e-9a1d-2b7c4e6f8a90";
    private readonly TempDir _dir = new();
    private readonly AgentConfigStore _config;
    private readonly FakeQuick _quick = new();
    private readonly FakeFrameSink _sink = new();
    private readonly FakeNotifier _notifier = new();
    private readonly LiveViewHost _host;
    private readonly ConcurrentQueue<WsEnvelope> _sent = new();

    public LiveViewHostTests()
    {
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _config.Update(c =>
        {
            c.DeviceId = "6f1c2b9e-1c1a-4d7e-9a43-1f0c6f3a9b11";
            c.Permissions.Add(new DevicePermissionsPayload(User, [Permission.Monitor, Permission.RemoteControl], false));
        });
        _host = new LiveViewHost(_config, _quick, _sink, _notifier, NullLogger<LiveViewHost>.Instance);
    }

    public void Dispose()
    {
        _host.Dispose();
        _dir.Dispose();
    }

    private Task Send(WsEnvelope env)
    {
        _sent.Enqueue(env);
        return Task.CompletedTask;
    }

    private static SessionRequestPayload Request(string id = "s1", List<Permission>? perms = null,
        ConnectionMethod method = ConnectionMethod.Relay) =>
        new(id, User, SessionKind.Desktop, method, perms ?? [Permission.RemoteControl], [], 1);

    private static async Task Eventually(Func<bool> condition)
    {
        for (int i = 0; i < 100 && !condition(); i++) await Task.Delay(20);
        Assert.True(condition());
    }

    [Fact]
    public void ViewPolicyNeedsRemoteControlOnBothSidesAndNoPause()
    {
        var cfg = _config.Current;
        Assert.Equal((true, null), SessionPolicy.DecideView(Request(), cfg));
        Assert.Equal((false, SessionPolicy.ReasonNoPermission), SessionPolicy.DecideView(Request(perms: [Permission.Monitor]), cfg));
        Assert.Equal((false, SessionPolicy.ReasonUnsupported), SessionPolicy.DecideView(Request(method: ConnectionMethod.Webrtc), cfg));
        var unknownUser = Request() with { UserId = "someone-else" };
        Assert.Equal((false, SessionPolicy.ReasonNoPermission), SessionPolicy.DecideView(unknownUser, cfg));
        _config.Update(c => c.RemoteAccessPaused = true);
        Assert.Equal((false, SessionPolicy.ReasonPaused), SessionPolicy.DecideView(Request(), _config.Current));
    }

    [Fact]
    public async Task AcceptedSessionStreamsFramesAndTellsThePersonAtThePc()
    {
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        Assert.Equal(WsTypes.SessionAccept, _sent.Single().Type);
        Assert.True(_host.Active);
        Assert.Single(_notifier.Notices);
        await Eventually(() => _sink.Frames.Count >= 3);
        Assert.All(_sink.Frames, f => Assert.Equal(("s1", 1280), f));

        _host.OnEnded("other");
        Assert.True(_host.Active);
        _host.OnEnded("s1");
        Assert.False(_host.Active);
        await _host.CurrentLoop;
        Assert.Equal(2, _notifier.Notices.Count); // started + ended
    }

    [Fact]
    public async Task RefusedWhenPausedOrWithoutPermission()
    {
        _config.Update(c => c.Permissions.Clear());
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        Assert.Equal(WsTypes.SessionReject, _sent.Single().Type);
        Assert.False(_host.Active);
        Assert.Empty(_notifier.Notices);
        Assert.Equal(0, _quick.FramesCaptured);
    }

    [Fact]
    public async Task PausingOrTheTrayStopsItAndTellsTheServer()
    {
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        _config.Update(c => c.RemoteAccessPaused = true);
        Assert.False(_host.Active);
        await Eventually(() => _sent.Any(e => e.Type == WsTypes.SessionEnd));

        _config.Update(c => c.RemoteAccessPaused = false);
        await _host.OnRequestAsync(Request("s2"), _config.Current.DeviceId, Send);
        _host.StopFromPc();
        Assert.False(_host.Active);
        await Eventually(() => _sent.Count(e => e.Type == WsTypes.SessionEnd) == 2);
    }

    [Fact]
    public async Task ServerSayingTheSessionIsGoneStopsTheLoop()
    {
        _sink.Throws = new BackendException(HttpStatusCode.Gone, null, "gone");
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        await Eventually(() => !_host.Active);
        Assert.DoesNotContain(_sent, e => e.Type == WsTypes.SessionEnd); // the server ended it already
    }

    [Fact]
    public async Task LockedScreenIsSkippedNotStreamed()
    {
        _quick.CaptureThrows = new CommandFailedException("SCREEN_UNAVAILABLE", "locked");
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        await Task.Delay(300);
        Assert.True(_host.Active);
        Assert.Empty(_sink.Frames);
        _quick.CaptureThrows = null;
        await Eventually(() => !_sink.Frames.IsEmpty);
    }
}
