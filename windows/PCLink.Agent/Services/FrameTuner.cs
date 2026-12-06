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

/// <summary>
/// Size and bitrate of an H.264 live screen (0.9.0), always up to 60 fps. <c>SHARP</c> and <c>FAST</c> are fixed;
/// <c>AUTO</c> starts at 1920 px and steps down when the phone cannot keep up (uploads that had to wait for it in a
/// quarter of a second's frames), back up after 10 s without waiting. Used by the frame loop only, except <see cref="Mode"/>.
/// </summary>
internal sealed class VideoTuner
{
    public const int Fps = 60;
    internal static readonly (int Side, int Bitrate)[] Steps = [(1280, 4_000_000), (1600, 7_000_000), (1920, 10_000_000)];
    /// <summary>An upload that took this long waited for the phone (the server lets 8 units through at once).</summary>
    internal static readonly TimeSpan Waited = TimeSpan.FromMilliseconds(40);
    internal const int Window = 60;
    internal const int CalmFramesToStepUp = 600;

    private volatile string _mode = FrameTuner.Auto;
    private int _step = Steps.Length - 1, _frames, _waits, _calm;

    public string Mode
    {
        get => _mode;
        set => _mode = value is FrameTuner.Sharp or FrameTuner.Fast ? value : FrameTuner.Auto;
    }

    public int Step => _step;

    public Commands.VideoSettings Current => _mode switch
    {
        FrameTuner.Sharp => new(1920, 16_000_000, Fps),
        FrameTuner.Fast => new(1280, 5_000_000, Fps),
        _ => new(Steps[_step].Side, Steps[_step].Bitrate, Fps),
    };

    /// <summary>One unit's upload took <paramref name="upload"/>.</summary>
    public void Report(TimeSpan upload)
    {
        if (_mode != FrameTuner.Auto) return;
        _frames++;
        if (upload >= Waited) _waits++;
        if (_frames < Window) return;
        if (_waits * 4 >= _frames && _step > 0) { _step--; _calm = 0; }
        else if (_waits == 0 && (_calm += _frames) >= CalmFramesToStepUp && _step < Steps.Length - 1) { _step++; _calm = 0; }
        else if (_waits > 0) _calm = 0;
        _frames = 0;
        _waits = 0;
    }
}
