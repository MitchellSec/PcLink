using System.Diagnostics;
using PCLink.Security;

namespace PCLink.Tests.Security;

public sealed class PathSandboxTests : IDisposable
{
    private readonly TempDir _dir = new();
    private readonly string _root;
    private readonly string _outside;
    private readonly PathSandbox _sandbox;

    public PathSandboxTests()
    {
        _root = Directory.CreateDirectory(_dir.Combine("root")).FullName;
        _outside = Directory.CreateDirectory(_dir.Combine("outside")).FullName;
        Directory.CreateDirectory(Path.Combine(_root, "sub"));
        File.WriteAllText(Path.Combine(_root, "sub", "a.txt"), "x");
        File.WriteAllText(Path.Combine(_outside, "secret.txt"), "s");
        _sandbox = new PathSandbox([_root]);
    }

    public void Dispose() => _dir.Dispose();

    [Theory]
    [InlineData(@"sub\a.txt")]
    [InlineData(@"sub\new-file.txt")]
    [InlineData(@"sub\.\a.txt")]
    [InlineData(@"sub\..\sub\a.txt")]
    [InlineData("sub/a.txt")]
    [InlineData("")]
    public void AcceptsPathsInsideRoot(string relative)
    {
        string input = relative.Length == 0 ? _root : Path.Combine(_root, relative);
        Assert.True(_sandbox.TryResolve(input, out var full, out var error), error);
        Assert.StartsWith(_root, full, StringComparison.OrdinalIgnoreCase);
    }

    [Fact]
    public void ResolvesToCanonicalPath()
    {
        string full = _sandbox.Resolve(_root + @"\sub\..\sub\a.txt");
        Assert.Equal(Path.Combine(_root, "sub", "a.txt"), full, ignoreCase: true);
    }

    [Theory]
    [InlineData(@"..\outside\secret.txt")]
    [InlineData(@"sub\..\..\outside\secret.txt")]
    [InlineData(@"..\root-evil\x.txt")] // prefix match must not be accepted
    public void RejectsTraversalOutsideRoot(string relative)
    {
        if (relative.Contains("root-evil")) Directory.CreateDirectory(_dir.Combine("root-evil"));
        Assert.False(_sandbox.TryResolve(Path.Combine(_root, relative), out _, out var error));
        Assert.NotNull(error);
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("   ")]
    [InlineData(@"\\server\share\file.txt")]
    [InlineData(@"\\?\C:\Windows\win.ini")]
    [InlineData(@"\\.\PhysicalDrive0")]
    [InlineData("//server/share/file.txt")]
    [InlineData(@"C:Windows\win.ini")]
    [InlineData(@"C:\Windows\win.ini")]
    [InlineData(@"relative\path.txt")]
    public void RejectsDangerousOrForeignPaths(string? path)
    {
        Assert.False(_sandbox.TryResolve(path, out var full, out var error));
        Assert.Equal("", full);
        Assert.NotNull(error);
    }

    [Theory]
    [InlineData(@"sub\a.txt:hidden")]
    [InlineData(@"sub\a.txt::$DATA")]
    [InlineData(@"sub\CON")]
    [InlineData(@"sub\nul.txt")]
    [InlineData(@"sub\COM1")]
    [InlineData(@"sub\lpt¹.log")]
    [InlineData(@"sub\a.txt.")]
    [InlineData(@"sub\a.txt ")]
    [InlineData("sub\\a\u0001.txt")]
    [InlineData("sub\\a\0.txt")]
    public void RejectsAdsReservedNamesAndSpecialCharacters(string relative)
    {
        Assert.False(_sandbox.TryResolve(_root + "\\" + relative, out _, out var error));
        Assert.NotNull(error);
    }

    [Fact]
    public void ResolveThrowsUnauthorizedAccess()
    {
        Assert.Throws<UnauthorizedAccessException>(() => _sandbox.Resolve(Path.Combine(_outside, "secret.txt")));
    }

    [Fact]
    public void RequiresAtLeastOneRoot()
    {
        Assert.Throws<ArgumentException>(() => new PathSandbox([]));
    }

    [Fact]
    public void AcceptsAnyOfSeveralRoots()
    {
        var sandbox = new PathSandbox([_root, _outside]);
        Assert.True(sandbox.TryResolve(Path.Combine(_outside, "secret.txt"), out _, out _));
    }

    [Fact]
    public void RejectsJunctionThatEscapesRoot()
    {
        string link = Path.Combine(_root, "escape");
        if (!TryCreateJunction(link, _outside)) return; // environment cannot create junctions
        Assert.False(_sandbox.TryResolve(Path.Combine(link, "secret.txt"), out _, out var error));
        Assert.Contains("Reparse point", error);
    }

    [Fact]
    public void AcceptsJunctionThatStaysInsideRoot()
    {
        string link = Path.Combine(_root, "inner");
        if (!TryCreateJunction(link, Path.Combine(_root, "sub"))) return;
        Assert.True(_sandbox.TryResolve(Path.Combine(link, "a.txt"), out _, out var error), error);
    }

    /// <summary>Directory junctions need no privilege (unlike symlinks without Developer Mode).</summary>
    private static bool TryCreateJunction(string link, string target)
    {
        var psi = new ProcessStartInfo("cmd.exe") { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
        psi.ArgumentList.Add("/c");
        psi.ArgumentList.Add("mklink");
        psi.ArgumentList.Add("/J");
        psi.ArgumentList.Add(link);
        psi.ArgumentList.Add(target);
        using var p = Process.Start(psi)!;
        p.WaitForExit(10_000);
        return p.ExitCode == 0 && Directory.Exists(link);
    }
}
