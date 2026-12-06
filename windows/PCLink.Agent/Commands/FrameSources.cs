using System.Drawing;
using PCLink.Core.Protocol;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using Vortice.Direct3D;
using Vortice.Direct3D11;
using Vortice.DXGI;

namespace PCLink.Agent.Commands;

/// <summary>Frames of one monitor for a live-screen session (0.8.1). Created per session, used by its frame loop only.</summary>
public interface IFrameSource : IDisposable
{
    /// <summary>The next frame as JPEG, or null when the screen did not change within <paramref name="wait"/>.</summary>
    CapturedImage? Next(int maxSide, long quality, TimeSpan wait);
}

public interface IFrameSourceFactory
{
    IFrameSource Open(int monitorIndex);
}

/// <summary>GDI capture through <see cref="IQuickActions.CaptureFrame"/>: always returns a frame (the 0.8.0 path).</summary>
public sealed class QuickFrameSourceFactory(IQuickActions quick) : IFrameSourceFactory
{
    public IFrameSource Open(int monitorIndex) => new QuickFrameSource(quick, monitorIndex);

    private sealed class QuickFrameSource(IQuickActions quick, int monitor) : IFrameSource
    {
        public CapturedImage? Next(int maxSide, long quality, TimeSpan wait) => quick.CaptureFrame(monitor, maxSide, quality);
        public void Dispose() { }
    }
}

/// <summary>
/// Desktop Duplication (DXGI) first: the GPU hands over only changed frames, a copy + box downscale + JPEG takes
/// ~10 ms at 1080p against ~100 ms with GDI. Falls back to GDI when duplication is not possible (rotated monitor, no
/// driver support, remote session). Like GDI, it cannot see the lock screen or the UAC secure desktop.
/// </summary>
public sealed class DxgiFrameSourceFactory(IQuickActions quick) : IFrameSourceFactory
{
    public IFrameSource Open(int monitorIndex)
    {
        try { return new DxgiFrameSource(monitorIndex); }
        catch (Exception ex) when (ex is not OutOfMemoryException and not CommandFailedException)
        {
            return new QuickFrameSourceFactory(quick).Open(monitorIndex);
        }
    }
}

internal sealed unsafe class DxgiFrameSource : IFrameSource
{
    private readonly int _monitor;
    private ID3D11Device? _device;
    private IDXGIOutputDuplication? _dup;
    private ID3D11Texture2D? _staging;
    private int _w, _h;
    private Bitmap? _scaled;
    private static readonly ImageCodecInfo Jpeg = ImageCodecInfo.GetImageEncoders().First(c => c.FormatID == ImageFormat.Jpeg.Guid);

    public DxgiFrameSource(int monitorIndex)
    {
        _monitor = monitorIndex;
        WindowsQuickActions.WithPhysicalPixels(() => { Create(); return 0; });
    }

    /// <summary>
    /// Calls <paramref name="use"/> with the DXGI adapter and output that show monitor <paramref name="monitor"/> (call inside
    /// <see cref="WindowsQuickActions.WithPhysicalPixels{T}"/>). Throws NotFound without that monitor, NotSupported when
    /// DXGI does not list it or it is rotated.
    /// </summary>
    internal static void FindOutput(int monitor, Action<IDXGIAdapter1, IDXGIOutput, Vortice.RawRect> use)
    {
        var bounds = WindowsQuickActions.MonitorBounds(monitor)
                     ?? throw new CommandFailedException(ErrorCodes.NotFound, $"There is no monitor {monitor + 1}.");
        using var factory = DXGI.CreateDXGIFactory1<IDXGIFactory1>();
        for (uint a = 0; factory.EnumAdapters1(a, out var adapter).Success; a++)
        {
            using (adapter)
            {
                for (uint o = 0; adapter.EnumOutputs(o, out var output).Success; o++)
                {
                    using (output)
                    {
                        var d = output.Description;
                        var r = d.DesktopCoordinates;
                        if (!d.AttachedToDesktop || r.Left != bounds.Left || r.Top != bounds.Top || r.Right != bounds.Right || r.Bottom != bounds.Bottom) continue;
                        if (d.Rotation is not (ModeRotation.Identity or ModeRotation.Unspecified))
                            throw new NotSupportedException("Rotated monitor");
                        use(adapter, output, r);
                        return;
                    }
                }
            }
        }
        throw new NotSupportedException("No DXGI output for this monitor");
    }

    private void Create() => FindOutput(_monitor, (adapter, output, r) =>
    {
        D3D11.D3D11CreateDevice(adapter, DriverType.Unknown, DeviceCreationFlags.BgraSupport, null, out ID3D11Device? device).CheckError();
        _device = device!;
        try { _dup = Duplicate(output, _device); }
        catch { Release(); throw; }
        _w = r.Right - r.Left;
        _h = r.Bottom - r.Top;
        _staging = _device.CreateTexture2D(new Texture2DDescription
        {
            Width = (uint)_w, Height = (uint)_h, MipLevels = 1, ArraySize = 1, Format = Format.B8G8R8A8_UNorm,
            SampleDescription = new SampleDescription(1, 0), Usage = ResourceUsage.Staging, CPUAccessFlags = CpuAccessFlags.Read,
        });
    });

    /// <summary>Desktop Duplication of <paramref name="output"/>; SCREEN_UNAVAILABLE on the secure desktop or when denied.</summary>
    internal static IDXGIOutputDuplication Duplicate(IDXGIOutput output, ID3D11Device device)
    {
        using var output1 = output.QueryInterface<IDXGIOutput1>();
        try { return output1.DuplicateOutput(device); }
        catch (SharpGen.Runtime.SharpGenException ex) when (ex.ResultCode == Vortice.DXGI.ResultCode.NotCurrentlyAvailable
                                                            || ex.ResultCode.Code == unchecked((int)0x80070005))
        {
            throw new CommandFailedException("SCREEN_UNAVAILABLE", "The screen cannot be captured right now.");
        }
    }

    public CapturedImage? Next(int maxSide, long quality, TimeSpan wait)
    {
        if (_dup is null)
        {
            // Lost earlier (resolution change, secure desktop): try again; SCREEN_UNAVAILABLE makes the loop wait.
            Release();
            WindowsQuickActions.WithPhysicalPixels(() => { Create(); return 0; });
        }
        var result = _dup!.AcquireNextFrame((uint)Math.Max(1, wait.TotalMilliseconds), out var info, out IDXGIResource? resource);
        if (result.Code == Vortice.DXGI.ResultCode.WaitTimeout.Code) return null;
        if (result.Failure)
        {
            // ACCESS_LOST and friends: rebuild on the next call.
            _dup.Dispose();
            _dup = null;
            throw new CommandFailedException("SCREEN_UNAVAILABLE", "The screen capture was interrupted.");
        }
        try
        {
            if (info.LastPresentTime == 0) return null; // only the pointer moved: the picture is the same
            using (var tex = resource!.QueryInterface<ID3D11Texture2D>()) _device!.ImmediateContext.CopyResource(_staging!, tex);
        }
        finally
        {
            resource?.Dispose();
            _dup.ReleaseFrame();
        }
        var ctx = _device!.ImmediateContext;
        var map = ctx.Map(_staging!, 0, MapMode.Read);
        try
        {
            var (w, h) = WindowsQuickActions.Fit(_w, _h, maxSide);
            if (_scaled is null || _scaled.Width != w || _scaled.Height != h)
            {
                _scaled?.Dispose();
                _scaled = new Bitmap(w, h, System.Drawing.Imaging.PixelFormat.Format32bppRgb);
            }
            var bd = _scaled.LockBits(new Rectangle(0, 0, w, h), ImageLockMode.WriteOnly, System.Drawing.Imaging.PixelFormat.Format32bppRgb);
            try { BoxScaler.Scale((byte*)map.DataPointer, _w, _h, (int)map.RowPitch, (byte*)bd.Scan0, w, h, bd.Stride); }
            finally { _scaled.UnlockBits(bd); }
        }
        finally { ctx.Unmap(_staging!, 0); }
        foreach (long q in new[] { quality, Math.Max(20, quality - 20) })
        {
            byte[] jpeg = Encode(_scaled, q);
            if (jpeg.Length <= 2 * 1024 * 1024) return new CapturedImage(jpeg, _scaled.Width, _scaled.Height);
        }
        throw new CommandFailedException("TOO_LARGE", "The image is too large.");
    }

    private static byte[] Encode(Bitmap bmp, long quality)
    {
        using var p = new EncoderParameters(1);
        p.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, quality);
        using var ms = new MemoryStream();
        bmp.Save(ms, Jpeg, p);
        return ms.ToArray();
    }

    private void Release()
    {
        _dup?.Dispose(); _dup = null;
        _staging?.Dispose(); _staging = null;
        _device?.Dispose(); _device = null;
    }

    public void Dispose()
    {
        Release();
        _scaled?.Dispose();
        _scaled = null;
    }
}

/// <summary>Area-average (box) downscale of 32-bit BGRX pixels; rows in parallel. Sharp text, no aliasing.</summary>
internal static unsafe class BoxScaler
{
    public static void Scale(byte* src, int srcW, int srcH, int srcPitch, byte* dst, int dstW, int dstH, int dstPitch)
    {
        double fx = (double)srcW / dstW, fy = (double)srcH / dstH;
        nint s = (nint)src, d = (nint)dst;
        Parallel.For(0, dstH, y =>
        {
            byte* sp = (byte*)s;
            int sy0 = Math.Min(srcH - 1, (int)(y * fy)), sy1 = Math.Clamp((int)((y + 1) * fy), sy0 + 1, srcH);
            uint* row = (uint*)((byte*)d + (long)y * dstPitch);
            for (int x = 0; x < dstW; x++)
            {
                int sx0 = Math.Min(srcW - 1, (int)(x * fx)), sx1 = Math.Clamp((int)((x + 1) * fx), sx0 + 1, srcW);
                uint b = 0, g = 0, r = 0, n = 0;
                for (int yy = sy0; yy < sy1; yy++)
                {
                    byte* p = sp + (long)yy * srcPitch + sx0 * 4;
                    for (int xx = sx0; xx < sx1; xx++, p += 4) { b += p[0]; g += p[1]; r += p[2]; n++; }
                }
                row[x] = b / n | (g / n) << 8 | (r / n) << 16;
            }
        });
    }
}
