using System.Text.Json;
using PCLink.Core.Protocol;
using PCLink.Security;

namespace PCLink.Tests.Security;

public class CommandValidatorTests
{
    private static readonly DateTimeOffset Now = new(2026, 12, 3, 12, 0, 0, TimeSpan.Zero);

    private static CommandDto Cmd(string type, string paramsJson = "{}", DateTimeOffset? created = null, DateTimeOffset? expires = null,
        string? id = null) => new()
    {
        Id = id ?? Guid.NewGuid().ToString(),
        Type = type,
        Params = JsonDocument.Parse(paramsJson).RootElement.Clone(),
        CreatedAt = created ?? Now.AddSeconds(-1),
        ExpiresAt = expires ?? Now.AddSeconds(59),
    };

    [Theory]
    [InlineData("POWER_LOCK", "{}")]
    [InlineData("POWER_SHUTDOWN", "{}")]
    [InlineData("POWER_SHUTDOWN", """{"delaySeconds":600}""")]
    [InlineData("POWER_RESTART", """{"delaySeconds":null}""")]
    [InlineData("PROCESS_KILL", """{"pid":1234,"name":"notepad.exe"}""")]
    [InlineData("APP_LAUNCH", """{"appId":"spotify_1"}""")]
    [InlineData("MEDIA_KEY", """{"key":"PLAY_PAUSE"}""")]
    [InlineData("MEDIA_SET_VOLUME", """{"level":0}""")]
    [InlineData("MEDIA_SET_VOLUME", """{"level":100}""")]
    [InlineData("SCREENSHOT", """{"monitorIndex":0}""")]
    [InlineData("WAKE_ON_LAN", """{"relayDeviceId":"6f1c2b9e-1c1a-4d7e-9a43-1f0c6f3a9b11","macAddresses":["AA:BB:CC:DD:EE:FF","aa-bb-cc-dd-ee-01"],"macAddress":"001122334455"}""")]
    [InlineData("MONITOR_LIST", "{}")]
    public void AcceptsValidCommands(string type, string json)
    {
        var r = new CommandValidator().Validate(Cmd(type, json), Now);
        Assert.True(r.Ok, r.Error);
        Assert.NotNull(r.Type);
    }

    [Fact]
    public void NullParamsAreTreatedAsEmptyObject()
    {
        var cmd = Cmd("POWER_LOCK");
        cmd.Params = default;
        Assert.True(new CommandValidator().Validate(cmd, Now).Ok);
    }

    [Theory]
    [InlineData("RUN_SHELL")]
    [InlineData("power_lock")]
    [InlineData("")]
    [InlineData("0")]
    public void RejectsUnknownTypes(string type)
    {
        var r = new CommandValidator().Validate(Cmd(type), Now);
        Assert.False(r.Ok);
        Assert.Equal(ErrorCodes.ValidationFailed, r.ErrorCode);
    }

    [Theory]
    [InlineData("not-a-uuid")]
    [InlineData("")]
    public void RejectsNonUuidIds(string id)
    {
        var r = new CommandValidator().Validate(Cmd("POWER_LOCK", id: id), Now);
        Assert.False(r.Ok);
        Assert.Equal(ErrorCodes.ValidationFailed, r.ErrorCode);
    }

    [Theory]
    [InlineData("POWER_LOCK", """{"x":1}""")]
    [InlineData("POWER_LOCK", "[]")]
    [InlineData("POWER_SHUTDOWN", """{"delaySeconds":601}""")]
    [InlineData("POWER_SHUTDOWN", """{"delaySeconds":-1}""")]
    [InlineData("POWER_SHUTDOWN", """{"delaySeconds":1.5}""")]
    [InlineData("POWER_SHUTDOWN", """{"delaySeconds":"10"}""")]
    [InlineData("PROCESS_KILL", """{"pid":0,"name":"x"}""")]
    [InlineData("PROCESS_KILL", """{"pid":12}""")]
    [InlineData("PROCESS_KILL", """{"pid":12,"name":"  "}""")]
    [InlineData("PROCESS_KILL", """{"name":"x"}""")]
    [InlineData("APP_LAUNCH", """{"appId":"..\\cmd.exe"}""")]
    [InlineData("APP_LAUNCH", """{"appId":"calc & del"}""")]
    [InlineData("APP_LAUNCH", "{}")]
    [InlineData("APP_LAUNCH", """{"appId":"x","args":"-c"}""")]
    [InlineData("MEDIA_KEY", """{"key":"EJECT"}""")]
    [InlineData("MEDIA_KEY", """{"key":3}""")]
    [InlineData("MEDIA_SET_VOLUME", """{"level":101}""")]
    [InlineData("MEDIA_SET_VOLUME", "{}")]
    [InlineData("SCREENSHOT", """{"monitorIndex":32}""")]
    [InlineData("WAKE_ON_LAN", """{"relayDeviceId":"nope"}""")]
    [InlineData("WAKE_ON_LAN", """{"macAddress":"ZZ:BB:CC:DD:EE:FF"}""")]
    [InlineData("WAKE_ON_LAN", """{"macAddress":42}""")]
    [InlineData("WAKE_ON_LAN", """{"macAddresses":"AA:BB:CC:DD:EE:FF"}""")]
    [InlineData("WAKE_ON_LAN", """{"macAddresses":[1]}""")]
    public void RejectsInvalidParams(string type, string json)
    {
        var r = new CommandValidator().Validate(Cmd(type, json), Now);
        Assert.False(r.Ok);
        Assert.Equal(ErrorCodes.ValidationFailed, r.ErrorCode);
    }

    [Fact]
    public void RejectsMoreThan16MacAddresses()
    {
        string macs = string.Join(",", Enumerable.Range(0, 17).Select(i => $"\"00:11:22:33:44:{i:X2}\""));
        Assert.False(new CommandValidator().Validate(Cmd("WAKE_ON_LAN", $$"""{"macAddresses":[{{macs}}]}"""), Now).Ok);
    }

    [Fact]
    public void RejectsExpiredCommand()
    {
        var r = new CommandValidator().Validate(Cmd("POWER_LOCK", created: Now.AddSeconds(-61), expires: Now.AddSeconds(-1)), Now);
        Assert.Equal("EXPIRED", r.ErrorCode);
    }

    [Fact]
    public void RejectsCommandOlderThan60sEvenWithoutExpiry()
    {
        var cmd = Cmd("POWER_LOCK", created: Now.AddSeconds(-61));
        cmd.ExpiresAt = null;
        Assert.Equal("EXPIRED", new CommandValidator().Validate(cmd, Now).ErrorCode);
    }

    [Fact]
    public void RejectsFutureTimestampsAndLongExpiry()
    {
        var v = new CommandValidator();
        Assert.Equal(ErrorCodes.ValidationFailed, v.Validate(Cmd("POWER_LOCK", created: Now.AddMinutes(5), expires: Now.AddMinutes(6)), Now).ErrorCode);
        Assert.Equal(ErrorCodes.ValidationFailed, v.Validate(Cmd("POWER_LOCK", expires: Now.AddHours(1)), Now).ErrorCode);
    }

    [Fact]
    public void RejectsCommandWithoutTimestamps()
    {
        var cmd = Cmd("POWER_LOCK");
        cmd.CreatedAt = null;
        cmd.ExpiresAt = null;
        Assert.False(new CommandValidator().Validate(cmd, Now).Ok);
    }

    [Fact]
    public void RejectsReplayedId()
    {
        var v = new CommandValidator();
        var cmd = Cmd("POWER_LOCK");
        Assert.True(v.Validate(cmd, Now).Ok);
        var again = v.Validate(cmd, Now.AddSeconds(1));
        Assert.False(again.Ok);
        Assert.Equal(ErrorCodes.ReplayDetected, again.ErrorCode);
    }

    [Fact]
    public void InvalidCommandDoesNotConsumeId()
    {
        var v = new CommandValidator();
        string id = Guid.NewGuid().ToString();
        Assert.False(v.Validate(Cmd("POWER_LOCK", """{"x":1}""", id: id), Now).Ok);
        Assert.True(v.Validate(Cmd("POWER_LOCK", id: id), Now).Ok);
    }

    [Fact]
    public void EnforcesLocalPermissionSnapshot()
    {
        var v = new CommandValidator();
        var granted = new HashSet<Permission> { Permission.Monitor, Permission.Media };
        var denied = v.Validate(Cmd("POWER_SHUTDOWN"), Now, granted);
        Assert.Equal(ErrorCodes.PermissionDenied, denied.ErrorCode);
        Assert.True(v.Validate(Cmd("MEDIA_INFO"), Now, granted).Ok);
        Assert.False(v.Validate(Cmd("SCREENSHOT", """{"monitorIndex":0}"""), Now, new HashSet<Permission>()).Ok);
    }

    [Fact]
    public void EveryCommandTypeHasAPermissionAndParamSchema()
    {
        foreach (var t in Enum.GetValues<CommandType>())
        {
            _ = CommandPermissions.Required(t);
            _ = CommandValidator.ValidateParams(t, JsonDocument.Parse("{}").RootElement); // must not throw (KeyNotFound)
        }
    }

    [Fact]
    public void ErrorMessagesTruncateAttackerControlledText()
    {
        var r = new CommandValidator().Validate(Cmd(new string('X', 5000)), Now);
        Assert.True(r.Error!.Length < 200);
    }
}

public class ProtectedProcessesTests
{
    [Theory]
    [InlineData(4, "anything")]
    [InlineData(0, "Idle")]
    [InlineData(500, "lsass.exe")]
    [InlineData(500, "LSASS")]
    [InlineData(500, " winlogon.EXE ")]
    [InlineData(500, "PCLink.Agent")]
    [InlineData(500, "MsMpEng.exe")]
    public void ProtectsCriticalProcesses(int pid, string name) => Assert.True(ProtectedProcesses.IsProtected(pid, name));

    [Fact]
    public void ProtectsOwnProcess() => Assert.True(ProtectedProcesses.IsProtected(Environment.ProcessId, "testhost"));

    [Theory]
    [InlineData(1234, "notepad.exe")]
    [InlineData(1234, "chrome")]
    public void AllowsOrdinaryProcesses(int pid, string name) => Assert.False(ProtectedProcesses.IsProtected(pid, name));
}
