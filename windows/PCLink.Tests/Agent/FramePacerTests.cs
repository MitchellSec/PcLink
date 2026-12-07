using PCLink.Agent.Commands;
using Xunit;

namespace PCLink.Tests.Agent;

/// <summary>1.0.1: the live screen keeps about 60 frames a second whatever happens on the screen.</summary>
public sealed class FramePacerTests
{
    private static readonly FramePacer Pacer = new(60);

    /// <summary>Simulates 10 s in 1 ms steps with the screen changing every <paramref name="changeMs"/> (0 = still).</summary>
    private static (double Fps, double WorstDelayMs) Run(double changeMs)
    {
        double encoded = 0, change = 0, nextChange = changeMs > 0 ? changeMs : double.MaxValue, worst = 0;
        bool dirty = false, repeat = false;
        int frames = 0;
        for (double t = 1; t <= 10_000; t++)
        {
            if (t >= nextChange) { change = t; dirty = true; nextChange += changeMs; }
            TimeSpan sinceEncoded = TimeSpan.FromMilliseconds(t - encoded), sinceChange = TimeSpan.FromMilliseconds(t - change);
            bool go = dirty ? Pacer.UntilChange(sinceEncoded, repeat) == TimeSpan.Zero : Pacer.UntilRepeat(sinceEncoded, sinceChange) == TimeSpan.Zero;
            if (!go) continue;
            if (dirty) worst = Math.Max(worst, t - change);
            repeat = !dirty;
            dirty = false;
            encoded = t;
            frames++;
        }
        return (frames / 10.0, worst);
    }

    [Theory]
    [InlineData(0)]          // still screen
    [InlineData(500)]        // a blinking cursor
    [InlineData(1000.0 / 24)] // a film
    [InlineData(1000.0 / 30)]
    [InlineData(1000.0 / 60)]
    public void RateStaysNearSixty(double changeMs) => Assert.InRange(Run(changeMs).Fps, 55, 75);

    [Fact]
    public void FastMonitorIsStillCapped() => Assert.InRange(Run(1000.0 / 144).Fps, 55, 85);

    [Theory]
    [InlineData(500)]
    [InlineData(1000.0 / 30)]
    public void RepeatsNeverDelayARealChange(double changeMs) => Assert.Equal(0, Run(changeMs).WorstDelayMs);
}
