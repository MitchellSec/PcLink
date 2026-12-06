using System.ComponentModel;
using System.Text.Json;
using Microsoft.Extensions.Logging.Abstractions;
using PCLink.Agent.Commands;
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
    private readonly FakeQuick _quick = new();
    private readonly FakeSink _sink = new();
    private readonly FakeNotifier _notifier = new();
    private readonly CommandExecutor _exec;
    private readonly List<CommandUpdatePayload> _updates = [];

    public CommandExecutorTests()
    {
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _exec = new CommandExecutor(_config, _power, _quick, _sink, _notifier, NullLogger<CommandExecutor>.Instance);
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
        Grant(Permission.Processes);
        await Run(Cmd("APP_LIST"));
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

public sealed class QuickCommandExecutorTests : IDisposable
{
    private const string User = "8d3f2a10-55b2-4c3e-9a1d-2b7c4e6f8a90";
    private readonly TempDir _dir = new();
    private readonly AgentConfigStore _config;
    private readonly FakeQuick _quick = new();
    private readonly FakeSink _sink = new();
    private readonly FakeNotifier _notifier = new();
    private readonly FakeClipboard _clip = new();
    private readonly CommandExecutor _exec;
    private readonly List<CommandUpdatePayload> _updates = [];

    public QuickCommandExecutorTests()
    {
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _exec = new CommandExecutor(_config, new NoPower(), _quick, _sink, _notifier, NullLogger<CommandExecutor>.Instance, _clip);
    }

    public void Dispose() => _dir.Dispose();

    private void Grant(params Permission[] perms) =>
        _config.Update(c => { c.Permissions.Clear(); c.Permissions.Add(new DevicePermissionsPayload(User, [.. perms], false)); });

    private static CommandDto Cmd(string type, object? @params = null) => new()
    {
        Id = Guid.NewGuid().ToString(),
        UserId = User,
        Type = type,
        Params = JsonSerializer.SerializeToElement(@params ?? new { }),
        CreatedAt = DateTimeOffset.UtcNow,
        ExpiresAt = DateTimeOffset.UtcNow.AddSeconds(60),
    };

    private Task Run(CommandDto cmd) => _exec.ExecuteAsync(cmd, u => { _updates.Add(u); return Task.CompletedTask; });

    [Fact]
    public async Task MediaCommandsNeedMediaAndRunTheMatchingAction()
    {
        Grant(Permission.Monitor);
        await Run(Cmd("MEDIA_KEY", new { key = "PLAY_PAUSE" }));
        Assert.Empty(_quick.Calls);
        Assert.StartsWith(ErrorCodes.PermissionDenied, _updates[^1].Error);

        Grant(Permission.Media);
        await Run(Cmd("MEDIA_KEY", new { key = "NEXT" }));
        await Run(Cmd("MEDIA_SET_VOLUME", new { level = 30 }));
        await Run(Cmd("MEDIA_INFO"));
        Assert.Equal(["key:Next", "volume:30", "info"], _quick.Calls);
        var info = _updates[^1];
        Assert.Equal(CommandStatus.Succeeded, info.Status);
        Assert.Equal("Song", info.Result!.Value.GetProperty("title").GetString());
        Assert.Equal(40, info.Result!.Value.GetProperty("volume").GetInt32());
    }

    [Fact]
    public async Task ProcessListAndKillNeedProcesses_AndAKillFailureIsReported()
    {
        Grant(Permission.Processes);
        await Run(Cmd("PROCESS_LIST"));
        Assert.Equal("notepad", _updates[^1].Result!.Value.GetProperty("processes")[0].GetProperty("name").GetString());

        await Run(Cmd("PROCESS_KILL", new { pid = 10, name = "notepad" }));
        Assert.Equal(CommandStatus.Succeeded, _updates[^1].Status);
        Assert.Contains("kill:10:notepad", _quick.Calls);

        _quick.KillThrows = new CommandFailedException("PROCESS_PROTECTED", "protected");
        await Run(Cmd("PROCESS_KILL", new { pid = 600, name = "lsass" }));
        Assert.Equal(CommandStatus.Failed, _updates[^1].Status);
        Assert.StartsWith("PROCESS_PROTECTED", _updates[^1].Error);
    }

    [Fact]
    public async Task MonitorListNeedsOnlyMonitor()
    {
        Grant(Permission.Monitor);
        await Run(Cmd("MONITOR_LIST"));
        Assert.Equal(2560, _updates[^1].Result!.Value.GetProperty("monitors")[0].GetProperty("width").GetInt32());
    }

    [Fact]
    public async Task AScreenshotIsAlwaysAnnouncedUploadedAndReportedWithoutTheImage()
    {
        Grant(Permission.Monitor);
        await Run(Cmd("SCREENSHOT", new { monitorIndex = 0 }));
        Assert.Empty(_quick.Calls);
        Assert.Empty(_notifier.Notices);

        Grant(Permission.Screenshot);
        var cmd = Cmd("SCREENSHOT", new { monitorIndex = 1 });
        await Run(cmd);
        Assert.Equal(["capture:1"], _quick.Calls);
        Assert.Single(_notifier.Notices);
        Assert.Equal((cmd.Id, 4), Assert.Single(_sink.Uploads));
        var done = _updates[^1];
        Assert.Equal(CommandStatus.Succeeded, done.Status);
        Assert.Equal(1920, done.Result!.Value.GetProperty("width").GetInt32());
        Assert.False(done.Result!.Value.TryGetProperty("dataBase64", out _));
    }

    [Fact]
    public async Task ThePhoneCanPutTextOnTheClipboardOnlyWithClipboardAndThePcIsTold()
    {
        Grant(Permission.Monitor, Permission.Screenshot);
        await Run(Cmd("CLIPBOARD_SET", new { text = "olá" }));
        Assert.Null(_clip.Text);
        Assert.StartsWith("PERMISSION_DENIED", _updates[^1].Error);

        Grant(Permission.Clipboard);
        await Run(Cmd("CLIPBOARD_SET", new { text = "" }));
        await Run(Cmd("CLIPBOARD_SET", new { text = new string('x', 10_001) }));
        await Run(Cmd("CLIPBOARD_SET", new { text = "olá", extra = 1 }));
        Assert.Null(_clip.Text);
        Assert.Empty(_notifier.Notices);

        await Run(Cmd("CLIPBOARD_SET", new { text = "senha: café ☕" }));
        Assert.Equal("senha: café ☕", _clip.Text);
        Assert.Single(_notifier.Notices);
        Assert.Equal(CommandStatus.Succeeded, _updates[^1].Status);

        _clip.Throws = new CommandFailedException("CLIPBOARD_UNAVAILABLE", "busy");
        await Run(Cmd("CLIPBOARD_SET", new { text = "x" }));
        Assert.StartsWith("CLIPBOARD_UNAVAILABLE", _updates[^1].Error);
    }

    [Fact]
    public async Task ReadingTheClipboardIsAnnouncedUploadedAndReportedWithoutTheText()
    {
        Grant(Permission.Clipboard);
        _clip.Text = "texto do PC";
        var cmd = Cmd("CLIPBOARD_GET");
        await Run(cmd);
        Assert.Single(_notifier.Notices);
        Assert.Equal((cmd.Id, "texto do PC"), Assert.Single(_sink.Clipboard));
        var done = _updates[^1];
        Assert.Equal(CommandStatus.Succeeded, done.Status);
        Assert.Equal(11, done.Result!.Value.GetProperty("length").GetInt32());
        Assert.False(done.Result!.Value.GetProperty("truncated").GetBoolean());
        Assert.DoesNotContain("texto do PC", done.Result!.Value.GetRawText());

        // Nothing copied: nothing uploaded, length 0. Very long text is cut.
        _clip.Text = null;
        await Run(Cmd("CLIPBOARD_GET"));
        Assert.Equal(0, _updates[^1].Result!.Value.GetProperty("length").GetInt32());
        Assert.Single(_sink.Clipboard);
        _clip.Text = new string('y', CommandExecutor.MaxClipboardGetChars + 5);
        await Run(Cmd("CLIPBOARD_GET"));
        Assert.Equal(CommandExecutor.MaxClipboardGetChars, _sink.Clipboard[^1].Text.Length);
        Assert.True(_updates[^1].Result!.Value.GetProperty("truncated").GetBoolean());
    }

    [Fact]
    public async Task ALockedScreenOrAFailedUploadIsReportedAsFailed()

    {
        Grant(Permission.Screenshot);
        _quick.CaptureThrows = new CommandFailedException("SCREEN_UNAVAILABLE", "locked");
        await Run(Cmd("SCREENSHOT", new { monitorIndex = 0 }));
        Assert.StartsWith("SCREEN_UNAVAILABLE", _updates[^1].Error);
        Assert.Empty(_notifier.Notices);

        _quick.CaptureThrows = null;
        _sink.Throws = new HttpRequestException("offline");
        await Run(Cmd("SCREENSHOT", new { monitorIndex = 0 }));
        Assert.Equal(CommandStatus.Failed, _updates[^1].Status);
    }
}
