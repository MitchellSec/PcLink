using System.Text.Json;
using Microsoft.Extensions.Logging.Abstractions;
using PCLink.Agent.Commands;
using PCLink.Agent.Services;
using PCLink.Core.Config;
using PCLink.Core.Protocol;
using PCLink.Security;
using Xunit;

namespace PCLink.Tests.Agent;

/// <summary>0.10.1: files saved into folders of Downloads\PC Link, clipboard pictures as files, which also need FILES.</summary>
public sealed class FoldersAndImagesTests : IDisposable
{
    private const string User = "8d3f2a10-55b2-4c3e-9a1d-2b7c4e6f8a90";
    private readonly TempDir _dir = new();
    private readonly string _inbox;
    private readonly LocalFiles _files;
    private readonly AgentConfigStore _config;
    private readonly FakeSink _sink = new();
    private readonly FakeNotifier _notifier = new();
    private readonly FakeClipboard _clip = new();
    private readonly CommandExecutor _exec;
    private readonly List<CommandUpdatePayload> _updates = [];

    public FoldersAndImagesTests()
    {
        _inbox = _dir.Combine("Downloads", "PC Link");
        _files = new LocalFiles(_ => null, _inbox, _ => long.MaxValue);
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _exec = new CommandExecutor(_config, new NoPower(), new FakeQuick(), _sink, _notifier,
            NullLogger<CommandExecutor>.Instance, _clip, _files);
    }

    public void Dispose() => _dir.Dispose();

    [Fact]
    public void AFileGoesIntoItsFolderAndNeverOverwrites()
    {
        _files.Write(Guid.NewGuid().ToString(), "a.txt", 0, "um"u8.ToArray(), true, dir: "Fotos/Viagem");
        var again = _files.Write(Guid.NewGuid().ToString(), "a.txt", 0, "dois"u8.ToArray(), true, dir: "Fotos/Viagem");
        Assert.Equal("a (2).txt", again.SavedAs);
        Assert.Equal("um", File.ReadAllText(Path.Combine(_inbox, "Fotos", "Viagem", "a.txt")));
        Assert.Equal("dois", File.ReadAllText(Path.Combine(_inbox, "Fotos", "Viagem", "a (2).txt")));
    }

    [Theory]
    [InlineData("../fora")]
    [InlineData("a/../../b")]
    [InlineData("a//b")]
    [InlineData("a/CON")]
    [InlineData("1/2/3/4/5/6/7/8/9")]
    public void UnsafeFoldersAreRefusedHereAndByTheValidator(string dir)
    {
        var ex = Assert.Throws<CommandFailedException>(() => _files.Write(Guid.NewGuid().ToString(), "a.txt", 0, [1], true, dir: dir));
        Assert.Equal(ErrorCodes.ValidationFailed, ex.Code);
        Assert.NotNull(CommandValidator.ValidateParams(CommandType.FileWrite, JsonSerializer.SerializeToElement(
            new { uploadId = Guid.NewGuid().ToString(), name = "a.txt", offset = 0, length = 1, last = true, dir })));
    }

    [Fact]
    public void AFolderThatIsAJunctionIsNotFollowed()
    {
        string outside = Directory.CreateDirectory(_dir.Combine("Secret")).FullName;
        Directory.CreateDirectory(_inbox);
        string link = Path.Combine(_inbox, "link");
        var p = System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("cmd.exe", $"/c mklink /J \"{link}\" \"{outside}\"")
            { CreateNoWindow = true, UseShellExecute = false })!;
        p.WaitForExit();
        Assert.True(Directory.Exists(link), "mklink /J failed");
        var ex = Assert.Throws<CommandFailedException>(() => _files.Write(Guid.NewGuid().ToString(), "a.txt", 0, [1], true, dir: "link"));
        Assert.Equal("ACCESS_DENIED", ex.Code);
        Assert.Empty(Directory.GetFiles(outside));
    }

    [Fact]
    public async Task APictureSentFromThePhoneGoesOnTheClipboardAndIsAnnounced()
    {
        Grant(Permission.Clipboard, Permission.Files);
        Directory.CreateDirectory(_inbox);
        File.WriteAllBytes(Path.Combine(_inbox, "foto.png"), [1, 2, 3]);
        await Run(Cmd("CLIPBOARD_SET", new { imageFile = "foto.png" }));
        Assert.Equal(CommandStatus.Succeeded, _updates[^1].Status);
        Assert.Equal(Path.Combine(_inbox, "foto.png"), _clip.ImagePath);
        Assert.Single(_notifier.Notices); // never a hidden change: the person at the PC is told

        await Run(Cmd("CLIPBOARD_SET", new { imageFile = "nada.png" }));
        Assert.StartsWith(ErrorCodes.NotFound, _updates[^1].Error);
        File.WriteAllBytes(Path.Combine(_inbox, "texto.gif"), [1]);
        await Run(Cmd("CLIPBOARD_SET", new { imageFile = "texto.gif" }));
        Assert.StartsWith("NOT_AN_IMAGE", _updates[^1].Error);
    }

    [Fact]
    public async Task ACopiedPictureIsSavedAsPngAndNamedInTheResult()
    {
        Grant(Permission.Clipboard, Permission.Files);
        _clip.CopiedPng = [0x89, 0x50, 0x4E, 0x47];
        _clip.Text = "legenda";
        await Run(Cmd("CLIPBOARD_GET", new { image = true }));
        var result = _updates[^1].Result!.Value;
        string name = result.GetProperty("imageFile").GetString()!;
        Assert.Matches("^clipboard-\\d{8}-\\d{6}\\.png$", name);
        Assert.Equal(_clip.CopiedPng, File.ReadAllBytes(Path.Combine(_inbox, name)));
        Assert.Equal(7, result.GetProperty("length").GetInt32());

        // Without image: true, or with no picture copied, there is no file.
        _clip.CopiedPng = null;
        await Run(Cmd("CLIPBOARD_GET", new { image = true }));
        Assert.False(_updates[^1].Result!.Value.TryGetProperty("imageFile", out _));
        _clip.CopiedPng = [1];
        await Run(Cmd("CLIPBOARD_GET", new { }));
        Assert.False(_updates[^1].Result!.Value.TryGetProperty("imageFile", out _));
        Assert.Single(Directory.GetFiles(_inbox));
    }

    [Fact]
    public async Task PicturesNeedFilesAsWellAsClipboard()
    {
        Grant(Permission.Clipboard);
        await Run(Cmd("CLIPBOARD_GET", new { image = true }));
        Assert.StartsWith(ErrorCodes.PermissionDenied, _updates[^1].Error);
        await Run(Cmd("CLIPBOARD_SET", new { imageFile = "a.png" }));
        Assert.StartsWith(ErrorCodes.PermissionDenied, _updates[^1].Error);
        await Run(Cmd("CLIPBOARD_GET", new { }));
        Assert.Equal(CommandStatus.Succeeded, _updates[^1].Status);
    }

    [Theory]
    [InlineData("{\"imageFile\":\"a.txt\"}")]
    [InlineData("{\"imageFile\":\"x/a.png\"}")]
    [InlineData("{\"imageFile\":\"a.png\",\"text\":\"x\"}")]
    [InlineData("{\"imageFile\":5}")]
    public void TheValidatorRefusesABadPictureName(string json) =>
        Assert.NotNull(CommandValidator.ValidateParams(CommandType.ClipboardSet, JsonDocument.Parse(json).RootElement));

    private void Grant(params Permission[] perms) =>
        _config.Update(c => { c.Permissions.Clear(); c.Permissions.Add(new DevicePermissionsPayload(User, [.. perms], false)); });

    private static CommandDto Cmd(string type, object @params) => new()
    {
        Id = Guid.NewGuid().ToString(),
        UserId = User,
        Type = type,
        Params = JsonSerializer.SerializeToElement(@params),
        CreatedAt = DateTimeOffset.UtcNow,
        ExpiresAt = DateTimeOffset.UtcNow.AddSeconds(60),
    };

    private Task Run(CommandDto cmd) => _exec.ExecuteAsync(cmd, u => { _updates.Add(u); return Task.CompletedTask; });
}
