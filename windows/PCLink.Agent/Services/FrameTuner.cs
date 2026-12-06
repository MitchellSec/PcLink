namespace PCLink.Agent.Services;

/// <summary>
/// Picks the live-screen frame size, JPEG quality and pace (0.8.0). <c>SHARP</c> and <c>FAST</c> are fixed; <c>AUTO</c>
/// moves between steps by how long whole frames take (capture + upload + the phone fetching the previous one): three
/// quick frames in a row step up, two slow ones step down. Not thread-safe: used by the frame loop only, except
/// <see cref="Mode"/>, which the phone may change at any time.
/// </summary>
internal sealed class FrameTuner
{
    public const string Auto = "AUTO", Sharp = "SHARP", Fast = "FAST";
    /// <summary>AUTO stops at 1600 px: bigger frames cost the phone more to decode than they add on its screen (1920 = SHARP).</summary>
    internal static readonly (int Side, long Quality)[] Steps = [(800, 40), (960, 45), (1280, 55), (1440, 60), (1600, 64)];
    internal const int StartStep = 2;
    internal static readonly TimeSpan Quick = TimeSpan.FromMilliseconds(110);
    internal static readonly TimeSpan Slow = TimeSpan.FromMilliseconds(260);

    private volatile string _mode = Auto;
    private int _step = StartStep, _quickRun, _slowRun;

    public string Mode
    {
        get => _mode;
        set => _mode = value is Sharp or Fast ? value : Auto;
    }

    public int Step => _step;

    public (int MaxSide, long Quality, TimeSpan MinInterval) Current => _mode switch
    {
        Sharp => (1920, 72, TimeSpan.FromMilliseconds(40)),
        Fast => (960, 42, TimeSpan.FromMilliseconds(33)),
        _ => (Steps[_step].Side, Steps[_step].Quality, TimeSpan.FromMilliseconds(33)),
    };

    /// <summary>One uploaded frame took <paramref name="cycle"/> from capture until the server took it.</summary>
    public void Report(TimeSpan cycle)
    {
        if (_mode != Auto) return;
        if (cycle <= Quick) { _quickRun++; _slowRun = 0; }
        else if (cycle >= Slow) { _slowRun++; _quickRun = 0; }
        else { _quickRun = 0; _slowRun = 0; }
        if (_quickRun >= 3 && _step < Steps.Length - 1) { _step++; _quickRun = 0; }
        if (_slowRun >= 2 && _step > 0) { _step--; _slowRun = 0; }
    }
}
