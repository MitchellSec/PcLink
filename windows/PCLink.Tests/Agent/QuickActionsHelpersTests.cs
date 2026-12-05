using PCLink.Agent.Commands;

namespace PCLink.Tests.Agent;

public sealed class QuickActionsHelpersTests
{
    [Theory]
    [InlineData(1920, 1080, 1920, 1080)]
    [InlineData(3840, 2160, 1920, 1080)]
    [InlineData(2560, 1440, 1920, 1080)]
    [InlineData(1080, 2400, 864, 1920)]
    [InlineData(1280, 720, 1280, 720)]
    public void ScreenshotsAreFittedToTheLongestSide(int w, int h, int ew, int eh) =>
        Assert.Equal((ew, eh), WindowsQuickActions.Fit(w, h, WindowsQuickActions.MaxScreenshotSide));

    [Theory]
    [InlineData("Spotify.exe", "Spotify")]
    [InlineData("chrome", "chrome")]
    [InlineData("Microsoft.ZuneMusic_8wekyb3d8bbwe!Microsoft.ZuneMusic", "Microsoft.ZuneMusic")]
    [InlineData("", null)]
    [InlineData(null, null)]
    public void MediaAppNamesAreReadable(string? aumid, string? expected) =>
        Assert.Equal(expected, WindowsQuickActions.AppName(aumid));

    [Fact]
    public void MonitorsCanBeListedOnThisPc()
    {
        var monitors = new WindowsQuickActions().ListMonitors().Monitors;
        if (monitors.Count == 0) return; // headless CI session
        Assert.Equal(0, monitors[0].Index);
        Assert.True(monitors[0].Primary);
        Assert.All(monitors, m => Assert.True(m.Width > 0 && m.Height > 0));
    }
}
