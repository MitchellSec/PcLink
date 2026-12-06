using System.Diagnostics;
using System.Text;
using System.Text.Json;
using Microsoft.Extensions.Logging.Abstractions;
using PCLink.Agent.Commands;
using PCLink.Agent.Services;
using PCLink.Core.Config;
using PCLink.Core.Protocol;
using PCLink.Security;
using Xunit;

namespace PCLink.Tests.Agent;

/// <summary>0.9.5 files: allowed roots only, no escape through ".." or links, chunks both ways, never overwriting.</summary>
public sealed class FileCommandsTests : IDisposable
{
    private const string User = "8d3f2a10-55b2-4c3e-9a1d-2b7c4e6f8a90";
    private readonly TempDir _dir = new();
    private readonly string _docs, _inbox, _outside;
    private long _free = long.MaxValue;
    private readonly LocalFiles _files;
    private readonly AgentConfigStore _config;
    private readonly FakeSink _sink = new();
    private readonly FakeNotifier _notifier = new();
    private readonly CommandExecutor _exec;
    private readonly List<CommandUpdatePayload> _updates = [];

    public FileCommandsTests()
    {
        _docs = Directory.CreateDirectory(_dir.Combine("Documents")).FullName;
        _inbox = _dir.Combine("Downloads", "PC Link");
        _outside = Directory.CreateDirectory(_dir.Combine("Secret")).FullName;
        File.WriteAllText(Path.Combine(_outside, "key.txt"), "secret");
        _files = new LocalFiles(r => r == "DOCUMENTS" ? _docs : null, _inbox, _ => _free);
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _exec = new CommandExecutor(_config, new NoPower(), new FakeQuick(), _sink, _notifier,
            NullLogger<CommandExecutor>.Instance, new FakeClipboard(), _files);
    }

    public void Dispose() => _dir.Dispose();

    [Fact]
    public void ListShowsFoldersFirstAndSkipsHiddenEntries()
    {
        Directory.CreateDirectory(Path.Combine(_docs, "Zeta"));
        File.WriteAllText(Path.Combine(_docs, "alpha.txt"), "abc");
        string hidden = Path.Combine(_docs, "hidden.txt");
        File.WriteAllText(hidden, "x");
        File.SetAttributes(hidden, FileAttributes.Hidden);

        var list = _files.List("DOCUMENTS", "");
        Assert.Equal(["Zeta", "alpha.txt"], list.Entries.Select(e => e.Name));
        Assert.True(list.Entries[0].Dir);
        Assert.Null(list.Entries[0].Size);
        Assert.Equal(3, list.Entries[1].Size);
        Assert.False(list.Truncated);
    }

    [Fact]
    public void AHugeFolderIsCutToFitTheResultLimit()
    {
        for (int i = 0; i < 900; i++) File.WriteAllText(Path.Combine(_docs, $"arquivo-com-nome-comprido-número-{i:D4}.txt"), "");
        var list = _files.List("DOCUMENTS", "");
        Assert.True(list.Truncated);
        Assert.True(JsonSerializer.Serialize(list, PcLinkJson.Options).Length < 64 * 1024);
    }

    [Theory]
    [InlineData("..")]
    [InlineData("../Secret/key.txt")]
    [InlineData("a/../../Secret")]
    public void PathsCannotLeaveTheRoot(string path)
    {
        var ex = Assert.Throws<CommandFailedException>(() => _files.Resolve("DOCUMENTS", path));
        Assert.Equal("ACCESS_DENIED", ex.Code);
        Assert.NotNull(CommandValidator.ValidateParams(CommandType.FileList,
            JsonSerializer.SerializeToElement(new { root = "DOCUMENTS", path })));
    }

    [Fact]
    public void AJunctionToAnotherFolderIsNotFollowed()
    {
        string link = Path.Combine(_docs, "atalho");
        var p = Process.Start(new ProcessStartInfo("cmd.exe", $"/c mklink /J \"{link}\" \"{_outside}\"")
            { CreateNoWindow = true, UseShellExecute = false })!;
        p.WaitForExit();
        Assert.True(Directory.Exists(link), "mklink /J failed");

        Assert.DoesNotContain(_files.List("DOCUMENTS", "").Entries, e => e.Name == "atalho");
        var ex = Assert.Throws<CommandFailedException>(() => _files.Read("DOCUMENTS", "atalho/key.txt", 0, 100));
        Assert.Equal("ACCESS_DENIED", ex.Code);
    }

    [Fact]
    public void AnUnknownRootIsNotFound() =>
        Assert.Equal(ErrorCodes.NotFound, Assert.Throws<CommandFailedException>(() => _files.List("MUSIC", "")).Code);

    [Fact]
    public void ReadGoesChunkByChunkToTheEnd()
    {
        var bytes = Enumerable.Range(0, 10).Select(i => (byte)i).ToArray();
        File.WriteAllBytes(Path.Combine(_docs, "d.bin"), bytes);
        var a = _files.Read("DOCUMENTS", "d.bin", 0, 4);
        var b = _files.Read("DOCUMENTS", "d.bin", 8, 4);
        Assert.Equal([0, 1, 2, 3], a.Data);
        Assert.False(a.Eof);
        Assert.Equal(10, a.Size);
        Assert.Equal([8, 9], b.Data);
        Assert.True(b.Eof);
        Assert.True(_files.Read("DOCUMENTS", "d.bin", 10, 4).Eof);
    }

    [Fact]
    public void WriteAppendsInOrderAndNeverOverwrites()
    {
        Directory.CreateDirectory(_inbox);
        File.WriteAllText(Path.Combine(_inbox, "foto.jpg"), "old");
        string up = Guid.NewGuid().ToString();
        Assert.Null(_files.Write(up, "foto.jpg", 0, "abc"u8.ToArray(), false).SavedAs);
        var ex = Assert.Throws<CommandFailedException>(() => _files.Write(up, "foto.jpg", 2, "x"u8.ToArray(), false));
        Assert.Equal("OFFSET_MISMATCH", ex.Code);
        var done = _files.Write(up, "foto.jpg", 3, "def"u8.ToArray(), true);
        Assert.Equal("foto (2).jpg", done.SavedAs);
        Assert.Equal(6, done.Written);
        Assert.Equal("abcdef", File.ReadAllText(Path.Combine(_inbox, "foto (2).jpg")));
        Assert.Equal("old", File.ReadAllText(Path.Combine(_inbox, "foto.jpg")));
        Assert.Empty(Directory.GetFiles(_inbox, "*" + LocalFiles.PartSuffix));
        // An upload the agent does not know (e.g. after a restart) has to start over.
        Assert.Equal("OFFSET_MISMATCH", Assert.Throws<CommandFailedException>(
            () => _files.Write(Guid.NewGuid().ToString(), "b.txt", 5, "x"u8.ToArray(), true)).Code);
    }

    [Fact]
    public void ADamagedChunkIsRefusedAndNothingIsWritten()
    {
        string up = Guid.NewGuid().ToString();
        var ex = Assert.Throws<CommandFailedException>(
            () => _files.Write(up, "a.txt", 0, "abc"u8.ToArray(), true, LocalFiles.Sha256Hex("abd"u8.ToArray())));
        Assert.Equal("CHECKSUM_MISMATCH", ex.Code);
        Assert.False(File.Exists(Path.Combine(_inbox, "a.txt")));
        var ok = _files.Write(up, "a.txt", 0, "abc"u8.ToArray(), true, LocalFiles.Sha256Hex("abc"u8.ToArray()));
        Assert.Equal("a.txt", ok.SavedAs);
    }

    [Fact]
    public void ARetriedChunkIsAnsweredAgainWithoutWritingTwice()
    {
        string up = Guid.NewGuid().ToString();
        _files.Write(up, "r.txt", 0, "abc"u8.ToArray(), false);
        Assert.Equal(3, _files.Write(up, "r.txt", 0, "abc"u8.ToArray(), false).Written); // the answer was lost: same again
        var done = _files.Write(up, "r.txt", 3, "def"u8.ToArray(), true);
        var again = _files.Write(up, "r.txt", 3, "def"u8.ToArray(), true); // the last answer was lost too
        Assert.Equal(done, again);
        Assert.Equal("abcdef", File.ReadAllText(Path.Combine(_inbox, "r.txt")));
        Assert.Single(Directory.GetFiles(_inbox, "r*.txt"));
    }

    [Fact]
    public void TheValidatorTakesAnOptionalSha256AndRejectsABadOne()
    {
        object Write(object? sha) => sha is null
            ? new { uploadId = Guid.NewGuid().ToString(), name = "a.txt", offset = 0, length = 3, last = true }
            : new { uploadId = Guid.NewGuid().ToString(), name = "a.txt", offset = 0, length = 3, last = true, sha256 = sha };
        Assert.Null(CommandValidator.ValidateParams(CommandType.FileWrite, JsonSerializer.SerializeToElement(Write(null))));
        Assert.Null(CommandValidator.ValidateParams(CommandType.FileWrite,
            JsonSerializer.SerializeToElement(Write(LocalFiles.Sha256Hex("abc"u8.ToArray())))));
        foreach (object bad in new object[] { "abc", new string('A', 64), 5 })
            Assert.NotNull(CommandValidator.ValidateParams(CommandType.FileWrite, JsonSerializer.SerializeToElement(Write(bad))));
    }

    [Fact]
    public void ReadAndSha256HexAgree() =>
        Assert.Equal("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", LocalFiles.Sha256Hex("abc"u8.ToArray()));

    [Fact]
    public void WriteStopsWhenTheDiskIsAlmostFull()
    {
        _free = 1024;
        string up = Guid.NewGuid().ToString();
        Assert.Equal("DISK_FULL", Assert.Throws<CommandFailedException>(
            () => _files.Write(up, "a.txt", 0, "abc"u8.ToArray(), true)).Code);
        Assert.Empty(Directory.GetFiles(_inbox));
    }

    [Theory]
    [InlineData("CON")]
    [InlineData("nul.txt")]
    [InlineData("a/b.txt")]
    [InlineData("a?.txt")]
    [InlineData("name.")]
    public void UnsafeNamesAreRefused(string name)
    {
        Assert.False(LocalFiles.IsSafeName(name));
        Assert.False(CommandValidator.IsSafeFileName(name));
    }

    // ---------- through the executor ----------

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

    [Fact]
    public async Task FilesNeedTheFilesPermission()
    {
        Grant(Permission.Monitor, Permission.Clipboard);
        await Run(Cmd("FILE_LIST", new { root = "DOCUMENTS", path = "" }));
        Assert.StartsWith(ErrorCodes.PermissionDenied, _updates[^1].Error);
    }

    [Fact]
    public async Task ADownloadIsAnnouncedOnceAndItsChunksUploaded()
    {
        Grant(Permission.Files);
        File.WriteAllText(Path.Combine(_docs, "nota.txt"), "olá mundo");
        int size = Encoding.UTF8.GetByteCount("olá mundo");
        await Run(Cmd("FILE_READ", new { root = "DOCUMENTS", path = "nota.txt", offset = 0, length = 4 }));
        await Run(Cmd("FILE_READ", new { root = "DOCUMENTS", path = "nota.txt", offset = 4, length = 1024 }));
        Assert.Single(_notifier.Notices);
        Assert.Contains("nota.txt", _notifier.Notices[0]);
        Assert.Equal("olá mundo", Encoding.UTF8.GetString([.. _sink.FileUploads.SelectMany(u => u.Data)]));
        var last = _updates[^1].Result!.Value;
        Assert.Equal(size, last.GetProperty("size").GetInt64());
        Assert.True(last.GetProperty("eof").GetBoolean());
    }

    [Fact]
    public async Task AnUploadIsSavedInTheInboxAndAnnounced()
    {
        Grant(Permission.Files);
        string up = Guid.NewGuid().ToString();
        var first = Cmd("FILE_WRITE", new { uploadId = up, name = "relatório.pdf", offset = 0, length = 3, last = false });
        var second = Cmd("FILE_WRITE", new { uploadId = up, name = "relatório.pdf", offset = 3, length = 2, last = true });
        _sink.PhoneChunks[first.Id] = "abc"u8.ToArray();
        _sink.PhoneChunks[second.Id] = "de"u8.ToArray();
        await Run(first);
        await Run(second);
        Assert.Equal(CommandStatus.Succeeded, _updates[^1].Status);
        Assert.Equal("relatório.pdf", _updates[^1].Result!.Value.GetProperty("savedAs").GetString());
        Assert.Equal("abcde", File.ReadAllText(Path.Combine(_inbox, "relatório.pdf")));
        Assert.Equal(2, _notifier.Notices.Count);

        // A chunk that does not match the declared length is refused.
        var bad = Cmd("FILE_WRITE", new { uploadId = Guid.NewGuid().ToString(), name = "x.txt", offset = 0, length = 9, last = true });
        _sink.PhoneChunks[bad.Id] = "abc"u8.ToArray();
        await Run(bad);
        Assert.Equal(CommandStatus.Failed, _updates[^1].Status);
    }
}
