using System.Collections.Concurrent;
using System.Diagnostics;
using System.Runtime.InteropServices;
using Vortice.Direct3D;
using Vortice.Direct3D11;
using Vortice.DXGI;
using Vortice.MediaFoundation;

namespace PCLink.Agent.Commands;

/// <summary>One H.264 access unit in Annex B form (0.9.0).</summary>
public sealed record EncodedUnit(byte[] Data, bool Key, int Width, int Height);

/// <summary>Size cap (longest side), bitrate and frame rate of a video session.</summary>
public sealed record VideoSettings(int MaxSide, int Bitrate, int Fps);

/// <summary>Captures one monitor and encodes it; used by one session's loop only.</summary>
public interface IVideoSource : IDisposable
{
    /// <summary>The encoder in use, for the log.</summary>
    string Name { get; }

    /// <summary>The next access unit, or null when the screen did not change within <paramref name="wait"/>.</summary>
    EncodedUnit? Next(TimeSpan wait);

    /// <summary>How long the last unit took in the encoder (for the log).</summary>
    TimeSpan LastEncode => TimeSpan.Zero;
}

public interface IVideoEncoderFactory
{
    /// <summary>Whether this PC has a hardware H.264 encoder at all (checked once).</summary>
    bool Available { get; }

    IVideoSource Open(int monitorIndex, VideoSettings settings);
}

/// <summary>No video: sessions send JPEG frames (tests, or a PC without a hardware encoder).</summary>
public sealed class NoVideoEncoderFactory : IVideoEncoderFactory
{
    public bool Available => false;
    public IVideoSource Open(int monitorIndex, VideoSettings settings) => throw new NotSupportedException("No video encoder");
}

/// <summary>Annex B helpers.</summary>
internal static class AnnexB
{
    /// <summary>Whether the access unit holds an IDR slice (NAL type 5): a phone can start decoding there.</summary>
    public static bool HasIdr(ReadOnlySpan<byte> d)
    {
        for (int i = 0; i + 3 < d.Length; i++)
        {
            if (d[i] != 0 || d[i + 1] != 0) continue;
            int n = d[i + 2] == 1 ? i + 3 : d[i + 2] == 0 && i + 4 < d.Length && d[i + 3] == 1 ? i + 4 : -1;
            if (n < 0 || n >= d.Length) continue;
            int type = d[n] & 0x1F;
            if (type == 5) return true;
            if (type is 1) return false; // a non-IDR slice: this unit is a P frame
            i = n;
        }
        return false;
    }

    /// <summary>Even width and height no bigger than <paramref name="maxSide"/>, keeping the aspect ratio.</summary>
    public static (int W, int H) Fit(int w, int h, int maxSide)
    {
        double f = Math.Min(1.0, (double)maxSide / Math.Max(w, h));
        int fw = Math.Max(2, (int)(w * f) & ~1), fh = Math.Max(2, (int)(h * f) & ~1);
        return (fw, fh);
    }
}

/// <summary>
/// Hardware H.264 through Media Foundation (Intel Quick Sync, NVIDIA NVENC, AMD AMF): Desktop Duplication hands over
/// changed frames, the GPU video processor scales and converts them to NV12, the encoder MFT on the same GPU encodes
/// them. Nothing leaves the GPU until the compressed unit, so 1080p at 60 fps costs little CPU.
/// </summary>
public sealed class MediaFoundationVideoFactory : IVideoEncoderFactory
{
    private readonly Lazy<bool> _available = new(Probe);

    public bool Available => _available.Value;

    public IVideoSource Open(int monitorIndex, VideoSettings settings) => new H264ScreenEncoder(monitorIndex, settings);

    private static bool Probe()
    {
        try
        {
            H264ScreenEncoder.Startup();
            var activates = H264ScreenEncoder.HardwareEncoders();
            foreach (var a in activates) a.Dispose();
            return activates.Count > 0;
        }
        catch (Exception ex) when (ex is not OutOfMemoryException) { return false; }
    }
}

internal sealed unsafe class H264ScreenEncoder : IVideoSource
{
    private static readonly Guid H264 = new("34363248-0000-0010-8000-00AA00389B71");
    private static readonly Guid NV12 = new("3231564E-0000-0010-8000-00AA00389B71");
    private static readonly Guid Video = new("73646976-0000-0010-8000-00AA00389B71");
    private static readonly Guid LowLatency = new("9c27891a-ed7a-40e1-88e8-b22727a024ee");
    private static readonly Guid MaxKeyframeSpacing = new("c16eb52b-73a1-476f-8d62-839d6a020652");
    private const int Pool = 4;
    /// <summary>After this long without a change the last picture is encoded again, once or twice, to sharpen it.</summary>
    private static readonly TimeSpan Refine = TimeSpan.FromMilliseconds(250);
    private const int MaxRefines = 2;
    [DllImport("winmm.dll")] private static extern uint timeBeginPeriod(uint ms);
    [DllImport("winmm.dll")] private static extern uint timeEndPeriod(uint ms);
    private bool _timer;
    private static readonly object StartLock = new();
    private static bool _started;

    private readonly VideoSettings _settings;
    private readonly int _monitor;
    private IDXGIOutput? _output;
    private ID3D11Device? _device;
    private IDXGIOutputDuplication? _dup;
    private ID3D11VideoDevice? _vdev;
    private ID3D11VideoContext? _vctx;
    private ID3D11VideoProcessorEnumerator? _vpEnum;
    private ID3D11VideoProcessor? _vp;
    private ID3D11Texture2D? _bgra;
    private ID3D11VideoProcessorInputView? _inView;
    private readonly ID3D11Texture2D[] _nv12 = new ID3D11Texture2D[Pool];
    private readonly ID3D11VideoProcessorOutputView[] _outViews = new ID3D11VideoProcessorOutputView[Pool];
    private IMFDXGIDeviceManager? _manager;
    private IMFTransform? _mft;
    private IMFMediaEventGenerator? _events;
    private Thread? _pump;
    private readonly SemaphoreSlim _needInput = new(0);
    private readonly BlockingCollection<EncodedUnit> _outputs = new();
    private volatile Exception? _failure;
    private readonly Stopwatch _clock = Stopwatch.StartNew();
    private TimeSpan _lastEncoded;
    /// <summary>Frames closer than this are not encoded: 3/4 of a frame at the target rate, so 60 and 75 Hz monitors keep
    /// every frame (their pace is irregular when an app draws at its own rate) and a 144 Hz one sends every other.</summary>
    private readonly TimeSpan _minInterval;
    private bool _havePicture, _dirty;
    public TimeSpan LastEncode { get; private set; }
    internal int StatFrames, StatEncodes, StatEarly, StatNoInputMs, StatLate;
    private int _refines, _slot;
    /// <summary>Frames given to the encoder whose unit has not been returned yet.</summary>
    private int _inEncoder;
    private int _w, _h, _srcW, _srcH;

    public string Name { get; private set; } = "H.264";

    public H264ScreenEncoder(int monitor, VideoSettings settings)
    {
        _monitor = monitor;
        _settings = settings;
        _minInterval = TimeSpan.FromSeconds(0.75 / settings.Fps);
        // 1 ms timer while the session runs: the default 15.6 ms turns every short capture wait into a lost frame
        // (measured: ~34 fps instead of 60). Only this process is affected (Windows 10 2004+); ended in Dispose.
        _timer = timeBeginPeriod(1) == 0;
        Startup();
        try { WindowsQuickActions.WithPhysicalPixels(() => { Create(); return 0; }); }
        catch { Dispose(); throw; }
    }

    internal static void Startup()
    {
        lock (StartLock)
        {
            if (_started) return;
            MediaFactory.MFStartup(false).CheckError();
            _started = true;
        }
    }

    /// <summary>The hardware H.264 encoders, best first (the caller disposes them).</summary>
    internal static List<IMFActivate> HardwareEncoders()
    {
        var output = new RegisterTypeInfo { GuidMajorType = Video, GuidSubtype = H264 };
        // MFT_ENUM_FLAG_HARDWARE | MFT_ENUM_FLAG_SORTANDFILTER
        MediaFactory.MFTEnumEx(TransformCategoryGuids.VideoEncoder, 0x4 | 0x40, null, output, out IntPtr array, out uint count);
        var list = new List<IMFActivate>();
        try
        {
            for (int i = 0; i < count; i++) list.Add(new IMFActivate(Marshal.ReadIntPtr(array, i * IntPtr.Size)));
        }
        finally { if (array != IntPtr.Zero) Marshal.FreeCoTaskMem(array); }
        return list;
    }

    private void Create()
    {
        DxgiFrameSource.FindOutput(_monitor, (adapter, output, r) =>
        {
            D3D11.D3D11CreateDevice(adapter, DriverType.Unknown, DeviceCreationFlags.BgraSupport | DeviceCreationFlags.VideoSupport,
                null, out ID3D11Device? device).CheckError();
            _device = device!;
            _output = output.QueryInterface<IDXGIOutput>(); // outlives the finder's own reference
            _srcW = r.Right - r.Left;
            _srcH = r.Bottom - r.Top;
        });
        using (var mt = _device!.QueryInterface<ID3D11Multithread>()) mt.SetMultithreadProtected(true);
        _dup = DxgiFrameSource.Duplicate(_output!, _device);
        (_w, _h) = AnnexB.Fit(_srcW, _srcH, _settings.MaxSide);

        _vdev = _device.QueryInterface<ID3D11VideoDevice>();
        _vctx = _device.ImmediateContext.QueryInterface<ID3D11VideoContext>();
        _vpEnum = _vdev.CreateVideoProcessorEnumerator(new VideoProcessorContentDescription
        {
            InputFrameFormat = VideoFrameFormat.Progressive, InputWidth = (uint)_srcW, InputHeight = (uint)_srcH,
            OutputWidth = (uint)_w, OutputHeight = (uint)_h, Usage = VideoUsage.OptimalQuality,
            InputFrameRate = new Rational((uint)_settings.Fps, 1), OutputFrameRate = new Rational((uint)_settings.Fps, 1),
        });
        _vp = _vdev.CreateVideoProcessor(_vpEnum, 0);
        _bgra = _device.CreateTexture2D(new Texture2DDescription
        {
            Width = (uint)_srcW, Height = (uint)_srcH, MipLevels = 1, ArraySize = 1, Format = Format.B8G8R8A8_UNorm,
            SampleDescription = new SampleDescription(1, 0), Usage = ResourceUsage.Default, BindFlags = BindFlags.RenderTarget | BindFlags.ShaderResource,
        });
        _inView = _vdev.CreateVideoProcessorInputView(_bgra, _vpEnum,
            new VideoProcessorInputViewDescription { ViewDimension = VideoProcessorInputViewDimension.Texture2D });
        for (int i = 0; i < Pool; i++)
        {
            _nv12[i] = _device.CreateTexture2D(new Texture2DDescription
            {
                Width = (uint)_w, Height = (uint)_h, MipLevels = 1, ArraySize = 1, Format = Format.NV12,
                SampleDescription = new SampleDescription(1, 0), Usage = ResourceUsage.Default, BindFlags = BindFlags.RenderTarget,
            });
            _outViews[i] = _vdev.CreateVideoProcessorOutputView(_nv12[i], _vpEnum,
                new VideoProcessorOutputViewDescription { ViewDimension = VideoProcessorOutputViewDimension.Texture2D });
        }

        _manager = MediaFactory.MFCreateDXGIDeviceManager();
        _manager.ResetDevice(_device);
        var errors = new List<string>();
        foreach (var activate in HardwareEncoders())
        {
            using (activate)
            {
                if (_mft is not null) continue;
                string name = activate.GetString(TransformAttributeKeys.MftFriendlyNameAttribute);
                IMFTransform? mft = null;
                try
                {
                    mft = activate.ActivateObject<IMFTransform>();
                    var attrs = mft.Attributes;
                    attrs.Set(TransformAttributeKeys.TransformAsyncUnlock, 1u);
                    attrs.Set(LowLatency, 1u);
                    // Refused by an encoder of another GPU than the one showing this monitor.
                    mft.ProcessMessage(TMessageType.MessageSetD3DManager, (nuint)_manager.NativePointer);
                    mft.SetOutputType(0, OutputType(), 0);
                    mft.SetInputType(0, InputType(), 0);
                    _mft = mft;
                    Name = name;
                }
                catch (Exception ex) when (ex is not OutOfMemoryException)
                {
                    errors.Add($"{name}: {ex.Message.Trim()}");
                    try { mft?.QueryInterface<IMFShutdown>().Shutdown(); } catch (Exception) { }
                    mft?.Dispose();
                }
            }
        }
        if (_mft is null) throw new NotSupportedException("No hardware H.264 encoder for this monitor. " + string.Join("; ", errors));
        _mft.ProcessMessage(TMessageType.MessageCommandFlush, 0);
        _mft.ProcessMessage(TMessageType.MessageNotifyBeginStreaming, 0);
        _mft.ProcessMessage(TMessageType.MessageNotifyStartOfStream, 0);
        _events = _mft.QueryInterface<IMFMediaEventGenerator>();
        _pump = new Thread(PumpEvents) { IsBackground = true, Name = "PC Link H.264 events" };
        _pump.Start();
    }

    private IMFMediaType OutputType()
    {
        var t = MediaFactory.MFCreateMediaType();
        t.Set(MediaTypeAttributeKeys.MajorType, Video);
        t.Set(MediaTypeAttributeKeys.Subtype, H264);
        t.Set(MediaTypeAttributeKeys.AvgBitrate, (uint)_settings.Bitrate);
        t.Set(MediaTypeAttributeKeys.FrameSize, ((ulong)_w << 32) | (uint)_h);
        t.Set(MediaTypeAttributeKeys.FrameRate, ((ulong)_settings.Fps << 32) | 1u);
        t.Set(MediaTypeAttributeKeys.PixelAspectRatio, (1ul << 32) | 1u);
        t.Set(MediaTypeAttributeKeys.InterlaceMode, 2u); // progressive
        t.Set(MediaTypeAttributeKeys.Mpeg2Profile, 77u); // Main; low-latency mode sends no B frames
        t.Set(MaxKeyframeSpacing, (uint)(_settings.Fps * 2)); // a phone can (re)start every 2 s at the latest
        return t;
    }

    private IMFMediaType InputType()
    {
        var t = MediaFactory.MFCreateMediaType();
        t.Set(MediaTypeAttributeKeys.MajorType, Video);
        t.Set(MediaTypeAttributeKeys.Subtype, NV12);
        t.Set(MediaTypeAttributeKeys.FrameSize, ((ulong)_w << 32) | (uint)_h);
        t.Set(MediaTypeAttributeKeys.FrameRate, ((ulong)_settings.Fps << 32) | 1u);
        t.Set(MediaTypeAttributeKeys.PixelAspectRatio, (1ul << 32) | 1u);
        t.Set(MediaTypeAttributeKeys.InterlaceMode, 2u);
        return t;
    }

    /// <summary>The encoder is asynchronous: it asks for input and announces output through events.</summary>
    private void PumpEvents()
    {
        try
        {
            while (true)
            {
                using var ev = _events!.GetEvent(0);
                switch (ev.EventType)
                {
                    case MediaEventTypes.TransformNeedInput: _needInput.Release(); break;
                    case MediaEventTypes.TransformHaveOutput: TakeOutput(); break;
                }
            }
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            // MF_E_SHUTDOWN after Dispose ends the loop; anything else is a failure the next call reports.
            if (_mft is not null) _failure ??= ex;
            _outputs.CompleteAdding();
            _needInput.Release();
        }
    }

    private void TakeOutput()
    {
        var buffer = new OutputDataBuffer { StreamID = 0 };
        var r = _mft!.ProcessOutput(0, 1, ref buffer, out _);
        if (r.Code == Vortice.MediaFoundation.ResultCode.TransformStreamChange.Code)
        {
            using var t = _mft.GetOutputAvailableType(0, 0);
            _mft.SetOutputType(0, t, 0);
            return;
        }
        r.CheckError();
        using var sample = buffer.Sample!;
        using var b = sample.ConvertToContiguousBuffer();
        b.Lock(out IntPtr p, out _, out int len);
        byte[] data;
        try { data = new ReadOnlySpan<byte>((void*)p, len).ToArray(); }
        finally { b.Unlock(); }
        buffer.Events?.Dispose();
        _outputs.Add(new EncodedUnit(data, AnnexB.HasIdr(data), _w, _h));
    }

    public EncodedUnit? Next(TimeSpan wait)
    {
        if (_failure is { } f) throw new InvalidOperationException("The H.264 encoder failed: " + f.Message, f);
        if (_outputs.TryTake(out var ready)) { _inEncoder--; return ready; } // the unit of an earlier frame
        if (_dup is null)
        {
            // Lost earlier (resolution change, secure desktop): try again; SCREEN_UNAVAILABLE makes the loop wait.
            _dup = DxgiFrameSource.Duplicate(_output!, _device!);
        }
        // With a newer picture waiting to be encoded, only wait until it may go.
        var sinceLast = _clock.Elapsed - _lastEncoded;
        if (_dirty) wait = _minInterval - sinceLast;
        if (_dirty && wait < TimeSpan.FromMilliseconds(1)) wait = TimeSpan.Zero;
        else if (_inEncoder > 0) wait = TimeSpan.FromMilliseconds(2); // a unit is on its way: come back for it soon
        var result = _dup.AcquireNextFrame((uint)Math.Clamp(wait.TotalMilliseconds, 0, 10_000), out var info, out IDXGIResource? resource);
        bool changed = false;
        if (result.Success)
        {
            try
            {
                if (info.LastPresentTime != 0)
                {
                    using var tex = resource!.QueryInterface<ID3D11Texture2D>();
                    _device!.ImmediateContext.CopyResource(_bgra!, tex);
                    changed = true;
                }
            }
            finally
            {
                resource?.Dispose();
                _dup.ReleaseFrame();
            }
        }
        else if (result.Code != Vortice.DXGI.ResultCode.WaitTimeout.Code)
        {
            _dup.Dispose();
            _dup = null;
            throw new CommandFailedException("SCREEN_UNAVAILABLE", "The screen capture was interrupted.");
        }
        if (changed)
        {
            StatFrames++;
            _havePicture = true;
            _dirty = true;
            _refines = 0;
        }
        if (_dirty)
        {
            if (_clock.Elapsed - _lastEncoded < _minInterval - TimeSpan.FromMilliseconds(1)) { StatEarly++; return null; } // too soon: the next call encodes the newest
            _dirty = false;
            return Encode();
        }
        if (!_havePicture || _refines >= MaxRefines || _clock.Elapsed - _lastEncoded < Refine) return null;
        _refines++;
        return Encode();
    }

    private EncodedUnit? Encode()
    {
        var started = _clock.Elapsed;
        StatEncodes++;
        var w0 = _clock.Elapsed;
        bool asked = _needInput.Wait(TimeSpan.FromSeconds(2));
        StatNoInputMs += (int)(_clock.Elapsed - w0).TotalMilliseconds;
        if (!asked) throw new TimeoutException("The H.264 encoder stopped asking for frames.");
        if (_failure is { } f) throw new InvalidOperationException("The H.264 encoder failed: " + f.Message, f);
        int slot = _slot++ % Pool;
        var stream = new VideoProcessorStream { Enable = true, InputSurface = _inView! };
        _vctx!.VideoProcessorBlt(_vp!, _outViews[slot], 0, 1, [stream]);
        using var buffer = MediaFactory.MFCreateDXGISurfaceBuffer(typeof(ID3D11Texture2D).GUID, _nv12[slot], 0, false);
        using (var b2 = buffer.QueryInterface<IMF2DBuffer>()) buffer.CurrentLength = b2.ContiguousLength;
        using var sample = MediaFactory.MFCreateSample();
        sample.AddBuffer(buffer);
        _lastEncoded = _clock.Elapsed;
        sample.SampleTime = _lastEncoded.Ticks; // 100 ns units, like TimeSpan ticks
        sample.SampleDuration = TimeSpan.TicksPerSecond / _settings.Fps;
        _mft!.ProcessInput(0, sample, 0);
        // Low-latency encoders answer within a few ms; a unit that comes later is returned by the next call.
        _inEncoder++;
        // Pipelined: the encoder works on this frame while the next one is captured. Its unit (usually the previous
        // frame's) is returned now when ready, else by a later call. Waiting here for every frame halved the frame rate.
        LastEncode = _clock.Elapsed - started; // waiting for the encoder to ask, scaling, submitting
        if (_outputs.TryTake(out var unit)) { _inEncoder--; return unit; }
        StatLate++;
        return null;
    }

    public void Dispose()
    {
        var mft = _mft;
        if (mft is not null)
        {
            try { mft.ProcessMessage(TMessageType.MessageNotifyEndStreaming, 0); } catch (Exception) { }
            _mft = null; // tells the pump that MF_E_SHUTDOWN is expected
            try { using var s = mft.QueryInterface<IMFShutdown>(); s.Shutdown(); } catch (Exception) { }
            _pump?.Join(TimeSpan.FromSeconds(2));
            _events?.Dispose();
            mft.Dispose();
        }
        _manager?.Dispose();
        foreach (var v in _outViews) v?.Dispose();
        foreach (var t in _nv12) t?.Dispose();
        _inView?.Dispose();
        _bgra?.Dispose();
        _vp?.Dispose();
        _vpEnum?.Dispose();
        _vctx?.Dispose();
        _vdev?.Dispose();
        _dup?.Dispose();
        _output?.Dispose();
        _device?.Dispose();
        _outputs.Dispose();
        _needInput.Dispose();
        if (_timer) { timeEndPeriod(1); _timer = false; }
    }
}
