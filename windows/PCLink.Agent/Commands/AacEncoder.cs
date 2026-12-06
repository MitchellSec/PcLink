using System.Runtime.InteropServices;
using Vortice.MediaFoundation;

namespace PCLink.Agent.Commands;

/// <summary>Compresses the PC's sound for the phone (0.9.6): about 128 kbit/s instead of ~1.5 Mbit/s of PCM.</summary>
public interface IAudioEncoder : IDisposable
{
    /// <summary>ADTS frames for this PCM (none while the encoder fills its first frame).</summary>
    byte[] Encode(AudioChunk pcm);
}

public interface IAudioEncoderFactory
{
    bool Available { get; }
    /// <summary>Whether the encoder takes this format (AAC: 44100 or 48000 Hz, 1 or 2 channels).</summary>
    bool Supports(int rate, int channels) => rate is 44100 or 48000 && channels is 1 or 2;
    IAudioEncoder Open(int rate, int channels);
}

public sealed class NoAudioEncoderFactory : IAudioEncoderFactory
{
    public bool Available => false;
    public IAudioEncoder Open(int rate, int channels) => throw new NotSupportedException("No AAC encoder");
}

/// <summary>ADTS helpers (AAC frames with a 7-byte header each, 1024 samples per frame).</summary>
public static class Adts
{
    /// <summary>Number of whole ADTS frames, or -1 when the data is not a clean run of ADTS frames.</summary>
    public static int CountFrames(ReadOnlySpan<byte> d)
    {
        int n = 0, i = 0;
        while (i < d.Length)
        {
            if (d.Length - i < 7 || d[i] != 0xFF || (d[i + 1] & 0xF6) != 0xF0) return -1;
            int len = ((d[i + 3] & 0x03) << 11) | (d[i + 4] << 3) | (d[i + 5] >> 5);
            if (len < 7 || i + len > d.Length) return -1;
            i += len;
            n++;
        }
        return n;
    }
}

/// <summary>The Windows AAC encoder (a Media Foundation transform, part of Windows; missing on "N" editions without the
/// Media Feature Pack, where the PC sends PCM instead).</summary>
public sealed class MediaFoundationAacFactory : IAudioEncoderFactory
{
    private readonly Lazy<bool> _available = new(() =>
    {
        try { using var e = new MediaFoundationAacEncoder(48000, 2); return true; }
        catch (Exception ex) when (ex is not OutOfMemoryException) { return false; }
    });

    public bool Available => _available.Value;
    public IAudioEncoder Open(int rate, int channels) => new MediaFoundationAacEncoder(rate, channels);
}

internal sealed unsafe class MediaFoundationAacEncoder : IAudioEncoder
{
    private const int Bitrate = 128_000;
    private static readonly Guid Audio = new("73647561-0000-0010-8000-00AA00389B71");
    private readonly IMFTransform _mft;
    private readonly int _rate, _channels;
    private long _time;

    public MediaFoundationAacEncoder(int rate, int channels)
    {
        if (rate is not (44100 or 48000) || channels is not (1 or 2)) throw new NotSupportedException("AAC format");
        _rate = rate;
        _channels = channels;
        H264ScreenEncoder.Startup();
        var output = new RegisterTypeInfo { GuidMajorType = Audio, GuidSubtype = AudioFormatGuids.Aac };
        // MFT_ENUM_FLAG_SYNCMFT | MFT_ENUM_FLAG_SORTANDFILTER
        MediaFactory.MFTEnumEx(TransformCategoryGuids.AudioEncoder, 0x1 | 0x40, null, output, out IntPtr array, out uint count);
        var activates = new List<IMFActivate>();
        try { for (int i = 0; i < count; i++) activates.Add(new IMFActivate(Marshal.ReadIntPtr(array, i * IntPtr.Size))); }
        finally { if (array != IntPtr.Zero) Marshal.FreeCoTaskMem(array); }
        try
        {
            if (activates.Count == 0) throw new NotSupportedException("No AAC encoder on this PC");
            _mft = activates[0].ActivateObject<IMFTransform>();
        }
        finally { foreach (var a in activates) a.Dispose(); }

        using (var o = MediaFactory.MFCreateMediaType())
        {
            o.Set(MediaTypeAttributeKeys.MajorType, Audio);
            o.Set(MediaTypeAttributeKeys.Subtype, AudioFormatGuids.Aac);
            o.Set(MediaTypeAttributeKeys.AudioBitsPerSample, 16u);
            o.Set(MediaTypeAttributeKeys.AudioSamplesPerSecond, (uint)rate);
            o.Set(MediaTypeAttributeKeys.AudioNumChannels, (uint)channels);
            o.Set(MediaTypeAttributeKeys.AudioAvgBytesPerSecond, (uint)(Bitrate / 8));
            o.Set(MediaTypeAttributeKeys.AacPayloadType, 1u); // ADTS: every frame carries its own header
            _mft.SetOutputType(0, o, 0);
        }
        using (var i = MediaFactory.MFCreateMediaType())
        {
            i.Set(MediaTypeAttributeKeys.MajorType, Audio);
            i.Set(MediaTypeAttributeKeys.Subtype, AudioFormatGuids.Pcm);
            i.Set(MediaTypeAttributeKeys.AudioBitsPerSample, 16u);
            i.Set(MediaTypeAttributeKeys.AudioSamplesPerSecond, (uint)rate);
            i.Set(MediaTypeAttributeKeys.AudioNumChannels, (uint)channels);
            i.Set(MediaTypeAttributeKeys.AudioBlockAlignment, (uint)(2 * channels));
            i.Set(MediaTypeAttributeKeys.AudioAvgBytesPerSecond, (uint)(2 * channels * rate));
            _mft.SetInputType(0, i, 0);
        }
        _mft.ProcessMessage(TMessageType.MessageNotifyBeginStreaming, 0);
        _mft.ProcessMessage(TMessageType.MessageNotifyStartOfStream, 0);
    }

    public byte[] Encode(AudioChunk pcm)
    {
        if (pcm.Rate != _rate || pcm.Channels != _channels) throw new InvalidOperationException("Format changed");
        using (var buffer = MediaFactory.MFCreateMemoryBuffer(pcm.Pcm.Length))
        {
            buffer.Lock(out IntPtr p, out _, out _);
            try { Marshal.Copy(pcm.Pcm, 0, p, pcm.Pcm.Length); }
            finally { buffer.Unlock(); }
            buffer.CurrentLength = pcm.Pcm.Length;
            using var sample = MediaFactory.MFCreateSample();
            sample.AddBuffer(buffer);
            long frames = pcm.Pcm.Length / (2 * _channels);
            sample.SampleTime = _time * TimeSpan.TicksPerSecond / _rate;
            sample.SampleDuration = frames * TimeSpan.TicksPerSecond / _rate;
            _time += frames;
            _mft.ProcessInput(0, sample, 0);
        }
        using var result = new MemoryStream();
        var info = _mft.GetOutputStreamInfo(0);
        while (true)
        {
            using var outBuffer = MediaFactory.MFCreateMemoryBuffer(Math.Max(info.Size, 8192));
            using var outSample = MediaFactory.MFCreateSample();
            outSample.AddBuffer(outBuffer);
            var data = new OutputDataBuffer { StreamID = 0, Sample = outSample };
            var r = _mft.ProcessOutput(0, 1, ref data, out _);
            data.Events?.Dispose();
            if (r.Code == ResultCode.TransformNeedMoreInput.Code) break;
            r.CheckError();
            outBuffer.Lock(out IntPtr q, out _, out int len);
            try { result.Write(new ReadOnlySpan<byte>((void*)q, len)); }
            finally { outBuffer.Unlock(); }
        }
        return result.ToArray();
    }

    public void Dispose() => _mft.Dispose();
}
