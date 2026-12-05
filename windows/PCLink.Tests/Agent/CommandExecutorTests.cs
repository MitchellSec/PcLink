using System.ComponentModel;
using System.Text.Json;
using Microsoft.Extensions.Logging.Abstractions;
using PCLink.Agent.Services;
using PCLink.Core.Protocol;

namespace PCLink.Tests.Agent;

public sealed class CommandExecutorTests : IDisposable
{
    private const string User = "8d3f2a10-55b2-4c3e-9a1d-2b7c4e6f8a90";

    private sealed class FakePower : IPowerActions
    {
        public readonly List<string> Calls = [];
        public Exception? Throw;
        public void Lock() { if (Throw is not null) throw Throw; Calls.Add("lock"); }
        public void Sleep() => Calls.Add("sleep");
        public void Shutdown(bool restart, int graceSeconds, string message) =>
            Calls.Add($"{(restart ? "restart" : "shutdown")}:{graceSeconds}:{!string.IsNullOrWhiteSpace(message)}");
    }

    private readonly TempDir _dir = new();
    private readonly AgentConfigStore _config;
    private readonly FakePower _power = new();
    private readonly CommandExecutor _exec;
    private readonly List<CommandUpdatePayload> _updates = [];

    public CommandExecutorTests()
    {
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _exec = new CommandExecutor(_config, _power, NullLogger<CommandExecutor>.Instance);
    }

    public void Dispose() => _dir.Dispose();

    private void Grant(params Permission[] perms) =>
        _config.Update(c => { c.Permissions.Clear(); c.Permissions.Add(new DevicePermissionsPayload(User, [.. perms], false)); });

    private static CommandDto Cmd(string type, object? @params = null, string? user = User, DateTimeOffset? created = null) => new()
    {
        Id = Guid.NewGuid().ToString(),
        UserId = user,
        Type = type,
        Params = JsonSerializer.SerializeToElement(@params ?? new { }),
        CreatedAt = created ?? DateTimeOffset.UtcNow,
        ExpiresAt = (created ?? DateTimeOffset.UtcNow).AddSeconds(60),
    };

    private Task Run(CommandDto cmd) => _exec.ExecuteAsync(cmd, u => { _updates.Add(u); return Task.CompletedTask; });

    [Fact]
    public async Task WithoutAPermissionSnapshotNothingRuns()
    {
        await Run(Cmd("POWER_LOCK"));
        Assert.Empty(_power.Calls);
        var u = Assert.Single(_updates);
        Assert.Equal(CommandStatus.Failed, u.Status);
        Assert.StartsWith(ErrorCodes.PermissionDenied, u.Error);
    }

    [Fact]
    public async Task MonitorOnlyIsNotEnoughForPower()
    {
        Grant(Permission.Monitor);
        await Run(Cmd("POWER_SHUTDOWN"));
        Assert.Empty(_power.Calls);
        Assert.StartsWith(ErrorCodes.PermissionDenied, Assert.Single(_updates).Error);
    }

    [Fact]
    public async Task AnotherUsersSnapshotDoesNotCount()
    {
        Grant(Permission.Power);
        await Run(Cmd("POWER_LOCK", user: "someone-else"));
        Assert.Empty(_power.Calls);
    }

    [Fact]
    public async Task LockRunsAndReportsRunningThenSucceeded()
    {
        Grant(Permission.Monitor, Permission.Power);
        await Run(Cmd("POWER_LOCK"));
        Assert.Equal(["lock"], _power.Calls);
        Assert.Equal([CommandStatus.Running, CommandStatus.Succeeded], _updates.Select(u => u.Status));
    }

    [Fact]
    public async Task ShutdownAlwaysGivesAVisibleNotice_RestartKeepsALongerDelay()
    {
        Grant(Permission.Power);
        await Run(Cmd("POWER_SHUTDOWN", new { delaySeconds = 0 }));
        await Run(Cmd("POWER_RESTART", new { delaySeconds = 120 }));
        Assert.Equal([$"shutdown:{CommandExecutor.MinimumNoticeSeconds}:True", "restart:120:True"], _power.Calls);
    }

    [Fact]
    public async Task SleepReportsBeforeSleeping()
    {
        Grant(Permission.Power);
        await Run(Cmd("POWER_SLEEP"));
        Assert.Equal(["sleep"], _power.Calls);
        Assert.Equal(CommandStatus.Succeeded, _updates[^1].Status);
    }

    [Fact]
    public async Task ExpiredReplayedAndInvalidCommandsAreRefused()
    {
        Grant(Permission.Power);
        await Run(Cmd("POWER_LOCK", created: DateTimeOffset.UtcNow.AddMinutes(-5)));
        Assert.Equal(CommandStatus.Expired, _updates[^1].Status);

        var once = Cmd("POWER_LOCK");
        await Run(once);
        await Run(once);
        Assert.StartsWith(ErrorCodes.ReplayDetected, _updates[^1].Error);

        await Run(Cmd("POWER_SHUTDOWN", new { delaySeconds = 601 }));
        await Run(Cmd("POWER_LOCK", new { command = "calc.exe" }));
        await Run(Cmd("RUN_SCRIPT"));
        Assert.All(_updates.TakeLast(3), u => Assert.StartsWith(ErrorCodes.ValidationFailed, u.Error));
        Assert.Equal(["lock"], _power.Calls);
    }

    [Fact]
    public async Task OtherValidTypesAreNotRunYet()
    {
        Grant(Permission.Media);
        await Run(Cmd("MEDIA_INFO"));
        var u = Assert.Single(_updates);
        Assert.Equal(CommandStatus.Failed, u.Status);
        Assert.Empty(_power.Calls);
    }

    [Fact]
    public async Task AWindowsErrorIsReportedAsFailed()
    {
        Grant(Permission.Power);
        _power.Throw = new Win32Exception(5);
        await Run(Cmd("POWER_LOCK"));
        Assert.Equal(CommandStatus.Failed, _updates[^1].Status);
    }
}
