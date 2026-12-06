using System.Runtime.InteropServices;

namespace PCLink.Agent.Commands;

/// <summary>Signed 16-bit little-endian interleaved PCM (PROTOCOL.md: Live screen view → Audio, 0.9.1).</summary>
public sealed record AudioChunk(byte[] Pcm, int Rate, int Channels);

/// <summary>The PC's sound output while a live screen runs. <see cref="Next"/> returns null while nothing plays.</summary>
public interface IAudioSource : IDisposable
{
    AudioChunk? Next(TimeSpan wait);
}

public interface IAudioSourceFactory
{
    bool Available { get; }
    IAudioSource Open();
}

public sealed class NoAudioSourceFactory : IAudioSourceFactory
{
    public bool Available => false;
    public IAudioSource Open() => throw new NotSupportedException("No sound capture");
}

/// <summary>Converts the mix format to s16 and keeps at most two channels (center mixed into both when there are more).</summary>
internal static class PcmConvert
{
    /// <summary>
    /// The chunk at a rate the AAC encoder takes (44.1 / 48 kHz): unchanged, or averaged down by a whole factor
    /// (96 kHz → 48 kHz, 88.2 kHz → 44.1 kHz, …); null when no whole factor fits.
    /// </summary>
    public static AudioChunk? ForAac(AudioChunk c)
    {
        if (c.Rate is 44100 or 48000) return c;
        int factor = c.Rate % 48000 == 0 ? c.Rate / 48000 : c.Rate % 44100 == 0 ? c.Rate / 44100 : 0;
        if (factor < 2) return null;
        var src = MemoryMarshal.Cast<byte, short>(c.Pcm.AsSpan());
        int frames = src.Length / c.Channels / factor;
        var result = new byte[frames * c.Channels * 2];
        var dst = MemoryMarshal.Cast<byte, short>(result.AsSpan());
        for (int f = 0; f < frames; f++)
            for (int ch = 0; ch < c.Channels; ch++)
            {
                int sum = 0;
                for (int k = 0; k < factor; k++) sum += src[(f * factor + k) * c.Channels + ch];
                dst[f * c.Channels + ch] = (short)(sum / factor);
            }
        return new AudioChunk(result, c.Rate / factor, c.Channels);
    }

    public static byte[] ToS16(ReadOnlySpan<byte> data, int frames, int channels, bool isFloat, int bits, out int outChannels)
    {
        outChannels = Math.Min(channels, 2);
        var result = new byte[frames * outChannels * 2];
        var dst = MemoryMarshal.Cast<byte, short>(result.AsSpan());
        for (int f = 0; f < frames; f++)
        {
            float center = channels >= 3 ? Sample(data, f * channels + 2, isFloat, bits) * 0.5f : 0f;
            for (int c = 0; c < outChannels; c++)
            {
                float v = Sample(data, f * channels + c, isFloat, bits) + center;
                dst[f * outChannels + c] = (short)Math.Clamp((int)MathF.Round(v * 32767f), short.MinValue, short.MaxValue);
            }
        }
        return result;
    }

    private static float Sample(ReadOnlySpan<byte> data, int index, bool isFloat, int bits) => (isFloat, bits) switch
    {
        (true, 32) => BitConverter.ToSingle(data.Slice(index * 4, 4)),
        (false, 16) => BitConverter.ToInt16(data.Slice(index * 2, 2)) / 32768f,
        (false, 24) => ((data[index * 3] << 8 | data[index * 3 + 1] << 16 | data[index * 3 + 2] << 24) >> 8) / 8388608f,
        (false, 32) => BitConverter.ToInt32(data.Slice(index * 4, 4)) / 2147483648f,
        _ => 0f,
    };
}

/// <summary>WASAPI loopback of the default playback device: what the PC's speakers play, nothing from the microphone.</summary>
public sealed class WasapiLoopbackFactory : IAudioSourceFactory
{
    private readonly Lazy<bool> _available = new(() =>
    {
        try { using var s = new WasapiLoopbackSource(); return true; }
        catch (Exception ex) when (ex is COMException or InvalidCastException or NotSupportedException) { return false; }
    });

    public bool Available => _available.Value;
    public IAudioSource Open() => new WasapiLoopbackSource();
}

internal sealed class WasapiLoopbackSource : IAudioSource
{
    private const int LoopbackFlag = 0x00020000;
    private const int SilentFlag = 0x2;
    private readonly IAudioClient _client;
    private readonly IAudioCaptureClient _capture;
    private readonly int _rate, _channels, _bits, _blockAlign;
    private readonly bool _float;
    private bool _started;

    public WasapiLoopbackSource()
    {
        var enumerator = (IMMDeviceEnumerator)new MMDeviceEnumeratorCom();
        enumerator.GetDefaultAudioEndpoint(0 /* eRender */, 1 /* eMultimedia */, out var device);
        var iid = typeof(IAudioClient).GUID;
        device.Activate(ref iid, 0x17 /* CLSCTX_ALL */, IntPtr.Zero, out object o);
        _client = (IAudioClient)o;
        _client.GetMixFormat(out IntPtr fmt);
        try
        {
            ushort tag = (ushort)Marshal.ReadInt16(fmt, 0);
            _channels = Marshal.ReadInt16(fmt, 2);
            _rate = Marshal.ReadInt32(fmt, 4);
            _blockAlign = Marshal.ReadInt16(fmt, 12);
            _bits = Marshal.ReadInt16(fmt, 14);
            _float = tag == 3;
            if (tag == 0xFFFE) // WAVE_FORMAT_EXTENSIBLE: the sub-format GUID follows cbSize, valid bits and channel mask
            {
                var sub = new Guid(Enumerable.Range(0, 16).Select(i => Marshal.ReadByte(fmt, 24 + i)).ToArray());
                _float = sub == new Guid("00000003-0000-0010-8000-00aa00389b71");
                if (!_float && sub != new Guid("00000001-0000-0010-8000-00aa00389b71")) throw new NotSupportedException("Mix format " + sub);
            }
            else if (tag != 1 && tag != 3) throw new NotSupportedException("Mix format " + tag);
            if (_channels < 1 || _rate is < 8000 or > 192000) throw new NotSupportedException("Mix format");
            // 200 ms buffer (100-ns units); the loop below reads it every ~10 ms.
            _client.Initialize(0 /* shared */, LoopbackFlag, 2_000_000, 0, fmt, IntPtr.Zero);
        }
        finally { Marshal.FreeCoTaskMem(fmt); }
        var cid = typeof(IAudioCaptureClient).GUID;
        _client.GetService(ref cid, out object c);
        _capture = (IAudioCaptureClient)c;
    }

    public AudioChunk? Next(TimeSpan wait)
    {
        if (!_started) { _client.Start(); _started = true; }
        using var buffer = new MemoryStream();
        int outChannels = Math.Min(_channels, 2);
        var until = DateTime.UtcNow + wait;
        while (true)
        {
            _capture.GetNextPacketSize(out uint packet);
            while (packet > 0)
            {
                _capture.GetBuffer(out IntPtr data, out uint frames, out uint flags, out _, out _);
                if (frames > 0)
                {
                    byte[] pcm;
                    if ((flags & SilentFlag) != 0) pcm = new byte[frames * outChannels * 2];
                    else
                    {
                        var raw = new byte[frames * _blockAlign];
                        Marshal.Copy(data, raw, 0, raw.Length);
                        pcm = PcmConvert.ToS16(raw, (int)frames, _channels, _float, _bits, out _);
                    }
                    buffer.Write(pcm);
                }
                _capture.ReleaseBuffer(frames);
                _capture.GetNextPacketSize(out packet);
            }
            if (DateTime.UtcNow >= until) break;
            Thread.Sleep(10);
        }
        // Players that keep the device open send silence: nothing worth sending to the phone.
        if (buffer.Length == 0 || buffer.GetBuffer().AsSpan(0, (int)buffer.Length).IndexOfAnyExcept((byte)0) < 0) return null;
        return new AudioChunk(buffer.ToArray(), _rate, outChannels);
    }

    public void Dispose()
    {
        try { if (_started) _client.Stop(); } catch (COMException) { }
        Marshal.ReleaseComObject(_capture);
        Marshal.ReleaseComObject(_client);
    }

    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
    private class MMDeviceEnumeratorCom;

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMMDeviceEnumerator
    {
        void EnumAudioEndpoints(int dataFlow, int stateMask, out IntPtr devices);
        void GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice device);
    }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMMDevice
    {
        void Activate(ref Guid iid, int clsCtx, IntPtr activationParams, [MarshalAs(UnmanagedType.IUnknown)] out object iface);
    }

    [ComImport, Guid("1CB9AD4C-DBFA-4c32-B178-C2F568A703B2"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IAudioClient
    {
        void Initialize(int shareMode, int streamFlags, long bufferDuration, long periodicity, IntPtr format, IntPtr sessionGuid);
        void GetBufferSize(out uint frames);
        void GetStreamLatency(out long latency);
        void GetCurrentPadding(out uint padding);
        void IsFormatSupported(int shareMode, IntPtr format, out IntPtr closest);
        void GetMixFormat(out IntPtr format);
        void GetDevicePeriod(out long defaultPeriod, out long minimumPeriod);
        void Start();
        void Stop();
        void Reset();
        void SetEventHandle(IntPtr handle);
        void GetService(ref Guid iid, [MarshalAs(UnmanagedType.IUnknown)] out object service);
    }

    [ComImport, Guid("C8ADBD64-E71E-48a0-A4DE-185C395CD317"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IAudioCaptureClient
    {
        void GetBuffer(out IntPtr data, out uint frames, out uint flags, out ulong devicePosition, out ulong qpcPosition);
        void ReleaseBuffer(uint frames);
        void GetNextPacketSize(out uint frames);
    }
}
