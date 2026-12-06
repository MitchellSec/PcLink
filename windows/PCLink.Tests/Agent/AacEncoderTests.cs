using PCLink.Agent.Commands;
using Xunit;

namespace PCLink.Tests.Agent;

/// <summary>0.9.6: the Windows AAC encoder turns PCM into ADTS frames (skipped where Windows has no AAC encoder).</summary>
public sealed class AacEncoderTests
{
    [Fact]
    public void OneSecondOfToneBecomesAboutFortySevenAdtsFrames()
    {
        var factory = new MediaFoundationAacFactory();
        if (!factory.Available) return; // "N" editions without the Media Feature Pack
        using var enc = factory.Open(48000, 2);
        using var all = new MemoryStream();
        for (int c = 0; c < 25; c++) // 25 × 40 ms
        {
            var pcm = new byte[1920 * 4];
            for (int f = 0; f < 1920; f++)
            {
                short v = (short)(Math.Sin(2 * Math.PI * 440 * (c * 1920 + f) / 48000.0) * 8000);
                BitConverter.TryWriteBytes(pcm.AsSpan(f * 4), v);
                BitConverter.TryWriteBytes(pcm.AsSpan(f * 4 + 2), v);
            }
            all.Write(enc.Encode(new AudioChunk(pcm, 48000, 2)));
        }
        int frames = Adts.CountFrames(all.ToArray());
        Assert.InRange(frames, 40, 47); // 48000 / 1024 ≈ 46.9, minus the encoder's start-up delay
        Assert.InRange(all.Length, 8_000, 40_000); // ~128 kbit/s, far below 192 kB of PCM
    }

    [Fact]
    public void AdtsFramesAreCountedAndBrokenDataRefused()
    {
        byte[] frame = [0xFF, 0xF1, 0x50, 0x80, 0x01, 0x3F, 0xFC, 0x01, 0x02]; // length 9
        Assert.Equal(2, Adts.CountFrames([.. frame, .. frame]));
        Assert.Equal(-1, Adts.CountFrames([.. frame, 0x00]));
        Assert.Equal(-1, Adts.CountFrames([1, 2, 3, 4, 5, 6, 7]));
    }
}
