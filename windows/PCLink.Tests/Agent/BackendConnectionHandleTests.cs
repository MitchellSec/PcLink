using Microsoft.Extensions.Logging.Abstractions;
using PCLink.Agent.Services;
using PCLink.Core.Protocol;
using PCLink.Hardware;
using PCLink.Security;

namespace PCLink.Tests.Agent;

public sealed class BackendConnectionHandleTests : IDisposable
{
    private const string DeviceId = "6f1c2b9e-1c1a-4d7e-9a43-1f0c6f3a9b11";
    private static readonly Lazy<HardwareCollector> Hardware = new(() => new HardwareCollector(new() { EnableSensors = false }));

    private readonly TempDir _dir = new();
    private readonly AgentConfigStore _config;
    private readonly AgentState _state = new();
    private readonly DeviceIdentity _identity;
    private readonly HttpClient _http = new();
    private readonly BackendConnection _conn;

    public BackendConnectionHandleTests()
    {
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _config.Update(c => c.DeviceId = DeviceId);
        _identity = new DeviceIdentity(new DeviceKeyStore(_dir.Combine("device.key"), restrictAcl: false));
        _ = _identity.PublicKeySpkiBase64; // materialize the key on disk
        var backend = new BackendClient(_http, _config);
        _conn = new BackendConnection(_config, _state, backend, _identity, new DeviceTokenProvider(backend, _identity, _config),
            Hardware.Value, new CommandExecutor(_config, new NoPower(), new FakeQuick(), new FakeSink(), new FakeNotifier(),
                NullLogger<CommandExecutor>.Instance),
            NullLogger<BackendConnection>.Instance);
        _state.ConnectionState = ConnectionStates.Connected;
    }

    public void Dispose()
    {
        _conn.Dispose();
        _identity.Dispose();
        _http.Dispose();
        _dir.Dispose();
    }

    private static WsEnvelope Env(string type, object? payload = null) =>
        payload is null ? new WsEnvelope { Type = type } : WsEnvelope.Create(type, payload);

    [Fact]
    public void TelemetrySubscribeSwitchesToActiveCadence_UnsubscribeBackToIdle()
    {
        Assert.False(_conn.Interval.IsActive());
        _conn.Handle(Env(WsTypes.TelemetrySubscribe, new TelemetrySubscriptionPayload(DeviceId)));
        Assert.True(_conn.Interval.HasWatcher(BackendConnection.RemoteWatcherName));
        Assert.Equal(_conn.Interval.Active, _conn.Interval.Current());

        _conn.Handle(Env(WsTypes.TelemetryUnsubscribe));
        Assert.False(_conn.Interval.IsActive());
        Assert.Equal(_conn.Interval.Idle, _conn.Interval.Current());
    }

    [Fact]
    public async Task CommandExecuteIsRunAndReportedAsCommandUpdates()
    {
        var sent = new System.Collections.Concurrent.ConcurrentQueue<WsEnvelope>();
        _conn.Sender = e => { sent.Enqueue(e); return Task.CompletedTask; };
        _conn.Handle(Env(WsTypes.DevicePermissions, new DevicePermissionsPayload("u1", [Permission.Power], false)));
        _conn.Handle(Env(WsTypes.CommandExecute, new CommandDto
        {
            Id = Guid.NewGuid().ToString(), UserId = "u1", Type = "POWER_LOCK",
            Params = System.Text.Json.JsonSerializer.SerializeToElement(new { }),
            CreatedAt = DateTimeOffset.UtcNow, ExpiresAt = DateTimeOffset.UtcNow.AddSeconds(60),
        }));
        for (int i = 0; i < 50 && sent.Count < 2; i++) await Task.Delay(20);
        Assert.All(sent, e => Assert.Equal(WsTypes.CommandUpdate, e.Type));
        Assert.Equal([CommandStatus.Running, CommandStatus.Succeeded], sent.Select(e => e.PayloadAs<CommandUpdatePayload>()!.Status));
    }

    [Fact]
    public void DevicePermissionsUpsertsPerUser()
    {
        _conn.Handle(Env(WsTypes.DevicePermissions, new DevicePermissionsPayload("u1", [Permission.Monitor], false)));
        _conn.Handle(Env(WsTypes.DevicePermissions, new DevicePermissionsPayload("u2", [Permission.Media], true)));
        _conn.Handle(Env(WsTypes.DevicePermissions, new DevicePermissionsPayload("u1", [Permission.Monitor, Permission.Power], true)));

        var perms = _config.Current.Permissions;
        Assert.Equal(2, perms.Count);
        var u1 = Assert.Single(perms, p => p.UserId == "u1");
        Assert.Equal([Permission.Monitor, Permission.Power], u1.Permissions);
        Assert.True(u1.UnattendedAccess);
        Assert.Single(perms, p => p.UserId == "u2");

        // Persisted, not only in memory.
        Assert.Equal(2, new AgentConfigStore(_dir.Combine("agent.json")).Current.Permissions.Count);
    }

    [Fact]
    public void DeviceRevokedWipesIdentityAndReturnsToPairing()
    {
        _conn.Handle(Env(WsTypes.DevicePermissions, new DevicePermissionsPayload("u1", [Permission.Monitor], false)));
        string oldKey = _identity.PublicKeySpkiBase64;
        Assert.True(_identity.KeyExists);

        _conn.Handle(Env(WsTypes.DeviceRevoked, new { deviceId = DeviceId }));

        Assert.Null(_config.Current.DeviceId);
        Assert.Empty(_config.Current.Permissions);
        Assert.False(_identity.KeyExists);
        Assert.Equal(ConnectionStates.NotPaired, _state.ConnectionState);
        Assert.NotEqual(oldKey, _identity.PublicKeySpkiBase64); // next pairing uses a fresh key
    }

    [Theory]
    [InlineData(WsTypes.Error)]
    [InlineData(WsTypes.CommandExecute)]
    [InlineData(WsTypes.SessionRequest)]
    [InlineData("totally.unknown")]
    [InlineData("")]
    public void UnknownOrUnhandledTypesChangeNothing(string type)
    {
        _conn.Handle(Env(type, new ErrorPayload("X", "m", null)));
        Assert.Equal(DeviceId, _config.Current.DeviceId);
        Assert.Equal(ConnectionStates.Connected, _state.ConnectionState);
        Assert.False(_conn.Interval.IsActive());
    }

    [Theory]
    [InlineData(WsTypes.DevicePermissions, "\"oops\"")]
    [InlineData(WsTypes.DevicePermissions, """{"userId":"u1","permissions":["ROOT"],"unattendedAccess":false}""")]
    [InlineData(WsTypes.Error, "[1,2]")]
    public void MalformedPayloadsAreIgnoredWithoutThrowing(string type, string payloadJson)
    {
        var env = new WsEnvelope { Type = type, Payload = System.Text.Json.JsonDocument.Parse(payloadJson).RootElement.Clone() };
        _conn.Handle(env); // must not throw: an exception here would tear down the WebSocket
        Assert.Empty(_config.Current.Permissions);
        Assert.Equal(DeviceId, _config.Current.DeviceId);
    }

    [Theory]
    [InlineData(0, 0.8, 1.2)]
    [InlineData(1, 1.6, 2.4)]
    [InlineData(3, 6.4, 9.6)]
    [InlineData(6, 48, 72)]
    [InlineData(50, 48, 72)]
    public void BackoffIsExponentialWithJitterAndCapped(int attempt, double min, double max)
    {
        for (int i = 0; i < 20; i++)
        {
            double s = BackendConnection.Backoff(attempt).TotalSeconds;
            Assert.InRange(s, min, max);
        }
    }
}

internal sealed class NoPower : IPowerActions
{
    public int Locks;
    public void Lock() => Locks++;
    public void Sleep() { }
    public void Shutdown(bool restart, int graceSeconds, string message) { }
}

public sealed class PauseStateTests : IDisposable
{
    private const string User = "8d3f2a10-55b2-4c3e-9a1d-2b7c4e6f8a90";
    private static readonly Lazy<HardwareCollector> Hardware = new(() => new HardwareCollector(new() { EnableSensors = false }));
    private readonly TempDir _dir = new();
    private readonly AgentConfigStore _config;
    private readonly DeviceIdentity _identity;
    private readonly HttpClient _http = new();
    private readonly BackendConnection _conn;
    private readonly FakeQuick _quick = new();
    private readonly CommandExecutor _exec;

    public PauseStateTests()
    {
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _config.Update(c => c.DeviceId = "6f1c2b9e-1c1a-4d7e-9a43-1f0c6f3a9b11");
        _identity = new DeviceIdentity(new DeviceKeyStore(_dir.Combine("device.key"), restrictAcl: false));
        var backend = new BackendClient(_http, _config);
        _exec = new CommandExecutor(_config, new NoPower(), _quick, new FakeSink(), new FakeNotifier(), NullLogger<CommandExecutor>.Instance);
        _conn = new BackendConnection(_config, new AgentState(), backend, _identity, new DeviceTokenProvider(backend, _identity, _config),
            Hardware.Value, _exec, NullLogger<BackendConnection>.Instance);
    }

    public void Dispose()
    {
        _conn.Dispose();
        _identity.Dispose();
        _http.Dispose();
        _dir.Dispose();
    }

    [Fact]
    public async Task DeviceStateIsSentOnceAndAgainOnlyWhenPauseChanges()
    {
        var sent = new List<WsEnvelope>();
        _conn.Sender = e => { sent.Add(e); return Task.CompletedTask; };
        await _conn.SendStateAsync();
        await _conn.SendStateAsync();
        _config.Update(c => c.RemoteAccessPaused = true);
        await _conn.SendStateAsync();
        Assert.All(sent, e => Assert.Equal(WsTypes.DeviceState, e.Type));
        Assert.Equal([false, true], sent.Select(e => e.PayloadAs<DeviceStatePayload>()!.Paused));
    }

    [Fact]
    public async Task PausedPcRefusesEveryCommandUntilResumed()
    {
        _config.Update(c =>
        {
            c.Permissions.Add(new DevicePermissionsPayload(User, [Permission.Media], false));
            c.RemoteAccessPaused = true;
        });
        var updates = new List<CommandUpdatePayload>();
        CommandDto Cmd() => new()
        {
            Id = Guid.NewGuid().ToString(), UserId = User, Type = "MEDIA_KEY",
            Params = System.Text.Json.JsonSerializer.SerializeToElement(new { key = "NEXT" }),
            CreatedAt = DateTimeOffset.UtcNow, ExpiresAt = DateTimeOffset.UtcNow.AddSeconds(60),
        };
        await _exec.ExecuteAsync(Cmd(), u => { updates.Add(u); return Task.CompletedTask; });
        Assert.Empty(_quick.Calls);
        Assert.Equal(CommandStatus.Failed, updates[^1].Status);
        Assert.StartsWith(CommandExecutor.PausedError, updates[^1].Error);

        _config.Update(c => c.RemoteAccessPaused = false);
        await _exec.ExecuteAsync(Cmd(), u => { updates.Add(u); return Task.CompletedTask; });
        Assert.Equal(["key:Next"], _quick.Calls);
        Assert.Equal(CommandStatus.Succeeded, updates[^1].Status);
    }

    [Fact]
    public void PauseNoticesAreLocalized()
    {
        Assert.Equal("Acesso remoto pausado", TrayIcon.PauseNotice(true, pt: true).Title);
        Assert.Equal("Remote access resumed", TrayIcon.PauseNotice(false, pt: false).Title);
    }
}
