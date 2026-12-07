using System.Collections.Concurrent;
using System.Net;
using Microsoft.Extensions.Logging.Abstractions;
using PCLink.Agent.Commands;
using PCLink.Agent.Services;
using PCLink.Core.Config;
using PCLink.Core.Protocol;
using Xunit;

namespace PCLink.Tests.Agent;

internal sealed class FakeFrameSink : ILiveFrameSink
{
    public readonly ConcurrentQueue<(string Session, int Width)> Frames = new();
    public readonly ConcurrentQueue<EncodedUnit> Units = new();
    public readonly ConcurrentQueue<AudioChunk> Chunks = new();
    public Exception? AudioThrows;
    public readonly ConcurrentQueue<(byte[] Adts, int Rate, int Channels)> Aac = new();
    public Task UploadAacAsync(string sessionId, byte[] adts, int rate, int channels, CancellationToken ct)
    {
        if (AudioThrows is not null) throw AudioThrows;
        Aac.Enqueue((adts, rate, channels));
        return Task.Delay(5, ct);
    }
    public Task UploadAudioAsync(string sessionId, AudioChunk chunk, CancellationToken ct)
    {
        if (AudioThrows is not null) throw AudioThrows;
        Chunks.Enqueue(chunk);
        return Task.Delay(5, ct);
    }
    public Task UploadVideoAsync(string sessionId, EncodedUnit unit, CancellationToken ct)
    {
        if (Throws is not null) throw Throws;
        Units.Enqueue(unit);
        return Task.Delay(5, ct);
    }
    public Exception? Throws;
    public Task UploadAsync(string sessionId, CapturedImage frame, CancellationToken ct)
    {
        if (Throws is not null) throw Throws;
        Frames.Enqueue((sessionId, frame.Width));
        return Task.Delay(10, ct);
    }
}

internal sealed class FakeVideo(bool available = true, bool failOpen = false) : IVideoEncoderFactory
{
    public readonly ConcurrentQueue<VideoSettings> Opened = new();
    public bool Available => available;
    public IVideoSource Open(int monitorIndex, VideoSettings settings)
    {
        if (failOpen) throw new NotSupportedException("No hardware H.264 encoder");
        Opened.Enqueue(settings);
        return new Source(settings);
    }

    private sealed class Source(VideoSettings s) : IVideoSource
    {
        private int _n;
        public string Name => "Fake";
        public EncodedUnit? Next(TimeSpan wait) => new([0, 0, 0, 1, (byte)(_n++ == 0 ? 0x65 : 0x41)], _n == 1, s.MaxSide, s.MaxSide * 9 / 16);
        public void Dispose() { }
    }
}

internal sealed class FakeAudio(bool available = true, bool failOpen = false) : IAudioSourceFactory
{
    public int Opened;
    public bool Available => available;
    public IAudioSource Open()
    {
        if (failOpen) throw new InvalidOperationException("No playback device");
        Interlocked.Increment(ref Opened);
        return new Source();
    }

    private sealed class Source : IAudioSource
    {
        private int _n;
        public AudioChunk? Next(TimeSpan wait)
        {
            Thread.Sleep(5);
            return _n++ % 2 == 0 ? new AudioChunk(new byte[48 * 4 * 40], 48000, 2) : null; // silence in between
        }
        public void Dispose() { }
    }
}

public sealed class LiveViewHostTests : IDisposable
{
    private const string User = "8d3f2a10-55b2-4c3e-9a1d-2b7c4e6f8a90";
    private readonly TempDir _dir = new();
    private readonly AgentConfigStore _config;
    private readonly FakeQuick _quick = new();
    private readonly FakeFrameSink _sink = new();
    private readonly FakeNotifier _notifier = new();
    private readonly LiveViewHost _host;
    private readonly ConcurrentQueue<WsEnvelope> _sent = new();

    public LiveViewHostTests()
    {
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _config.Update(c =>
        {
            c.DeviceId = "6f1c2b9e-1c1a-4d7e-9a43-1f0c6f3a9b11";
            c.Permissions.Add(new DevicePermissionsPayload(User, [Permission.Monitor, Permission.RemoteControl], false));
        });
        _host = new LiveViewHost(_config, _quick, _sink, _notifier, NullLogger<LiveViewHost>.Instance);
    }

    public void Dispose()
    {
        _host.Dispose();
        _dir.Dispose();
    }

    private Task Send(WsEnvelope env)
    {
        _sent.Enqueue(env);
        return Task.CompletedTask;
    }

    private static SessionRequestPayload Request(string id = "s1", List<Permission>? perms = null,
        ConnectionMethod method = ConnectionMethod.Relay) =>
        new(id, User, SessionKind.Desktop, method, perms ?? [Permission.RemoteControl], [], 1);

    private static async Task Eventually(Func<bool> condition)
    {
        for (int i = 0; i < 100 && !condition(); i++) await Task.Delay(20);
        Assert.True(condition());
    }

    [Fact]
    public void ViewPolicyNeedsRemoteControlOnBothSidesAndNoPause()
    {
        var cfg = _config.Current;
        Assert.Equal((true, null), SessionPolicy.DecideView(Request(), cfg));
        Assert.Equal((false, SessionPolicy.ReasonNoPermission), SessionPolicy.DecideView(Request(perms: [Permission.Monitor]), cfg));
        Assert.Equal((false, SessionPolicy.ReasonUnsupported), SessionPolicy.DecideView(Request(method: ConnectionMethod.Webrtc), cfg));
        var unknownUser = Request() with { UserId = "someone-else" };
        Assert.Equal((false, SessionPolicy.ReasonNoPermission), SessionPolicy.DecideView(unknownUser, cfg));
        _config.Update(c => c.RemoteAccessPaused = true);
        Assert.Equal((false, SessionPolicy.ReasonPaused), SessionPolicy.DecideView(Request(), _config.Current));
    }

    [Fact]
    public async Task AcceptedSessionStreamsFramesAndTellsThePersonAtThePc()
    {
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        Assert.Equal(WsTypes.SessionAccept, _sent.Single().Type);
        Assert.True(_host.Active);
        Assert.Single(_notifier.Notices);
        await Eventually(() => _sink.Frames.Count >= 3);
        Assert.All(_sink.Frames, f => Assert.Equal(("s1", 1280), f));

        _host.OnEnded("other");
        Assert.True(_host.Active);
        _host.OnEnded("s1");
        Assert.False(_host.Active);
        await _host.CurrentLoop;
        Assert.Equal(2, _notifier.Notices.Count); // started + ended
    }

    [Fact]
    public async Task UnchangedScreenIsNotSentAgain()
    {
        _quick.SameFrames = true;
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        await Eventually(() => _quick.FramesCaptured >= 4);
        Assert.Single(_sink.Frames); // captured several times, uploaded once
        _quick.SameFrames = false;
        await Eventually(() => _sink.Frames.Count >= 2);
    }

    private LiveViewHost VideoHost(FakeVideo video) =>
        new(_config, _quick, _sink, _notifier, NullLogger<LiveViewHost>.Instance, new FakeRemoteInput(), null, video);

    [Fact]
    public async Task PhoneThatPlaysH264GetsVideoWhenThePcCanEncodeIt()
    {
        var video = new FakeVideo();
        using var host = VideoHost(video);
        await host.OnRequestAsync(Request() with { Video = ["H264"] }, _config.Current.DeviceId, Send);
        Assert.Equal("H264", _sent.Single().PayloadAs<SessionDecisionPayload>()!.Video);
        await Eventually(() => _sink.Units.Count >= 3);
        Assert.True(_sink.Units.First().Key); // the stream starts with a key unit
        Assert.Empty(_sink.Frames);
        Assert.Equal(new VideoSettings(1920, 10_000_000, 60), video.Opened.First());

        // Quality applies to video too: FAST reopens the encoder smaller.
        Assert.True(host.OnQuality(new SessionQualityPayload("s1", "FAST")));
        await Eventually(() => video.Opened.Count >= 2);
        Assert.Equal(1280, video.Opened.Last().MaxSide);
        host.OnEnded("s1");
        await host.CurrentLoop;
    }

    private LiveViewHost AudioHost(FakeAudio audio, IAudioEncoderFactory? aac = null) =>
        new(_config, _quick, _sink, _notifier, NullLogger<LiveViewHost>.Instance, new FakeRemoteInput(), null, new FakeVideo(), audio, aac);

    private sealed class FakeAac(bool available = true) : IAudioEncoderFactory
    {
        public bool Available => available;
        public IAudioEncoder Open(int rate, int channels) => new Enc();
        private sealed class Enc : IAudioEncoder
        {
            public byte[] Encode(AudioChunk pcm) => [0xFF, 0xF1, 0x50, 0x80, 0x01, 0x3F, 0xFC, 1, 2];
            public void Dispose() { }
        }
    }

    [Fact]
    public async Task APhoneThatPlaysAacGetsCompressedSound_ElsePcm()
    {
        using (var host = AudioHost(new FakeAudio(), new FakeAac()))
        {
            await host.OnRequestAsync(Request() with { Audio = ["AAC", "PCM16"] }, _config.Current.DeviceId, Send);
            Assert.Equal("AAC", _sent.Last().PayloadAs<SessionDecisionPayload>()!.Audio);
            await Eventually(() => _sink.Aac.Count >= 2);
            Assert.Empty(_sink.Chunks);
            Assert.All(_sink.Aac, a => Assert.Equal((48000, 2), (a.Rate, a.Channels)));
            host.OnEnded("s1");
            await host.CurrentAudio;
        }
        using (var host = AudioHost(new FakeAudio(), new FakeAac(available: false)))
        {
            await host.OnRequestAsync(Request("s2") with { Audio = ["AAC", "PCM16"] }, _config.Current.DeviceId, Send);
            Assert.Equal("PCM16", _sent.Last().PayloadAs<SessionDecisionPayload>()!.Audio);
            host.OnEnded("s2");
            await host.CurrentAudio;
        }
    }

    [Fact]
    public void HighRatesAreHalvedForAac()
    {
        var pcm = new byte[8 * 4]; // 8 stereo frames at 96 kHz
        for (int i = 0; i < 16; i++) BitConverter.TryWriteBytes(pcm.AsSpan(i * 2), (short)(i % 2 == 0 ? 100 : 300));
        var fit = PcmConvert.ForAac(new AudioChunk(pcm, 96000, 2))!;
        Assert.Equal((48000, 2, 16), (fit.Rate, fit.Channels, fit.Pcm.Length));
        Assert.Equal(100, BitConverter.ToInt16(fit.Pcm, 0));
        Assert.Equal(300, BitConverter.ToInt16(fit.Pcm, 2));
        Assert.Null(PcmConvert.ForAac(new AudioChunk(pcm, 32000, 2)));
    }

    [Fact]
    public async Task PhoneThatPlaysSoundHearsThePcAndThePersonAtThePcIsTold()
    {
        var audio = new FakeAudio();
        using var host = AudioHost(audio);
        await host.OnRequestAsync(Request() with { Video = ["H264"], Audio = ["PCM16"] }, _config.Current.DeviceId, Send);
        var accept = _sent.Single().PayloadAs<SessionDecisionPayload>()!;
        Assert.Equal("PCM16", accept.Audio);
        Assert.Equal("H264", accept.Video);
        Assert.Contains(_notifier.Notices, n => n.Contains("sound") || n.Contains("som"));
        await Eventually(() => _sink.Chunks.Count >= 3 && _sink.Units.Count >= 3); // picture and sound side by side
        Assert.All(_sink.Chunks, c => Assert.Equal((48000, 2), (c.Rate, c.Channels)));
        // Taken before the end: afterwards CurrentAudio / CurrentLoop are already Task.CompletedTask.
        Task audioLoop = host.CurrentAudio, videoLoop = host.CurrentLoop;
        host.OnEnded("s1");
        await audioLoop;
        await videoLoop;
        int after = _sink.Chunks.Count;
        await Task.Delay(50);
        Assert.Equal(after, _sink.Chunks.Count); // nothing once the session ended
    }

    [Fact]
    public async Task NoSoundWhenThePhoneDidNotAskOrThePcCannotCaptureIt()
    {
        using (var host = AudioHost(new FakeAudio()))
        {
            await host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
            Assert.Null(_sent.Last().PayloadAs<SessionDecisionPayload>()!.Audio);
            Assert.DoesNotContain(_notifier.Notices, n => n.Contains("sound") || n.Contains(" som "));
            host.OnEnded("s1");
            await host.CurrentLoop;
        }
        var unavailable = new FakeAudio(available: false);
        using (var host = AudioHost(unavailable))
        {
            await host.OnRequestAsync(Request("s2") with { Audio = ["PCM16"] }, _config.Current.DeviceId, Send);
            Assert.Null(_sent.Last().PayloadAs<SessionDecisionPayload>()!.Audio);
            host.OnEnded("s2");
            await host.CurrentLoop;
        }
        Assert.Equal(0, unavailable.Opened);
        Assert.Empty(_sink.Chunks);
    }

    [Fact]
    public async Task SoundProblemsNeverEndThePicture()
    {
        using (var host = AudioHost(new FakeAudio(failOpen: true)))
        {
            await host.OnRequestAsync(Request() with { Audio = ["PCM16"] }, _config.Current.DeviceId, Send);
            await host.CurrentAudio;
            int before = _sink.Frames.Count;
            await Eventually(() => _sink.Frames.Count > before + 2);
            Assert.Equal("s1", host.ActiveSessionId);
            host.OnEnded("s1");
            await host.CurrentLoop;
        }
        _sink.AudioThrows = new HttpRequestException("network down");
        using (var host = AudioHost(new FakeAudio()))
        {
            await host.OnRequestAsync(Request("s2") with { Audio = ["PCM16"] }, _config.Current.DeviceId, Send);
            await host.CurrentAudio.WaitAsync(TimeSpan.FromSeconds(5)); // gives up on sound after repeated errors
            Assert.Equal("s2", host.ActiveSessionId);
            host.OnEnded("s2");
            await host.CurrentLoop;
        }
    }

    [Fact]
    public void FloatSurroundBecomesSixteenBitStereoWithTheCenterInBoth()
    {
        // One frame of 6 float channels: L=0.5, R=-0.25, C=0.2, then LFE, SL, SR (ignored).
        float[] f = [0.5f, -0.25f, 0.2f, 0.9f, 0.9f, 0.9f, 2f, -2f, 0f, 0f, 0f, 0f];
        var raw = new byte[f.Length * 4];
        Buffer.BlockCopy(f, 0, raw, 0, raw.Length);
        var pcm = PcmConvert.ToS16(raw, 2, 6, isFloat: true, bits: 32, out int channels);
        Assert.Equal(2, channels);
        var s = new short[4];
        Buffer.BlockCopy(pcm, 0, s, 0, pcm.Length);
        Assert.Equal([(short)19660, (short)-4915, short.MaxValue, short.MinValue], s); // 0.6, -0.15, clamped
        var mono = PcmConvert.ToS16([0x00, 0x40], 1, 1, isFloat: false, bits: 16, out int one);
        Assert.Equal(1, one);
        Assert.Equal(new byte[] { 0x00, 0x40 }, mono);
    }

    [Fact]
    public async Task NoVideoWhenThePhoneDidNotAskOrThePcHasNoEncoder()

    {
        using (var host = VideoHost(new FakeVideo()))
        {
            await host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
            Assert.Null(_sent.Last().PayloadAs<SessionDecisionPayload>()!.Video);
            await Eventually(() => _sink.Frames.Count >= 1);
            host.OnEnded("s1");
            await host.CurrentLoop;
        }
        using (var host = VideoHost(new FakeVideo(available: false)))
        {
            await host.OnRequestAsync(Request("s2") with { Video = ["H264"] }, _config.Current.DeviceId, Send);
            Assert.Null(_sent.Last().PayloadAs<SessionDecisionPayload>()!.Video);
            host.OnEnded("s2");
            await host.CurrentLoop;
        }
        Assert.Empty(_sink.Units);
    }

    [Fact]
    public async Task EncoderThatCannotOpenFallsBackToJpegFrames()
    {
        using var host = VideoHost(new FakeVideo(failOpen: true));
        await host.OnRequestAsync(Request() with { Video = ["H264"] }, _config.Current.DeviceId, Send);
        await Eventually(() => _sink.Frames.Count >= 2); // the server then tells the phone VIDEO_UNAVAILABLE
        Assert.Empty(_sink.Units);
        Assert.True(host.Active);
        host.OnEnded("s1");
        await host.CurrentLoop;
    }

    [Fact]
    public async Task PhoneQualityChoiceChangesTheFrameSettingsOfItsSessionOnly()
    {
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        await Eventually(() => _quick.FramesCaptured >= 1);
        Assert.Equal(FrameTuner.Auto, _host.CurrentQuality);
        Assert.False(_host.OnQuality(new SessionQualityPayload("other", FrameTuner.Sharp)));
        Assert.True(_host.OnQuality(new SessionQualityPayload("s1", FrameTuner.Sharp)));
        await Eventually(() => _quick.LastMaxSide == 1920);
        Assert.True(_host.OnQuality(new SessionQualityPayload("s1", "ULTRA"))); // unknown → AUTO
        Assert.Equal(FrameTuner.Auto, _host.CurrentQuality);
    }

    [Fact]
    public async Task RefusedWhenPausedOrWithoutPermission()
    {
        _config.Update(c => c.Permissions.Clear());
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        Assert.Equal(WsTypes.SessionReject, _sent.Single().Type);
        Assert.False(_host.Active);
        Assert.Empty(_notifier.Notices);
        Assert.Equal(0, _quick.FramesCaptured);
    }

    [Fact]
    public async Task PausingOrTheTrayStopsItAndTellsTheServer()
    {
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        _config.Update(c => c.RemoteAccessPaused = true);
        Assert.False(_host.Active);
        await Eventually(() => _sent.Any(e => e.Type == WsTypes.SessionEnd));

        _config.Update(c => c.RemoteAccessPaused = false);
        await _host.OnRequestAsync(Request("s2"), _config.Current.DeviceId, Send);
        _host.StopFromPc();
        Assert.False(_host.Active);
        await Eventually(() => _sent.Count(e => e.Type == WsTypes.SessionEnd) == 2);
    }

    [Fact]
    public async Task ServerSayingTheSessionIsGoneStopsTheLoop()
    {
        _sink.Throws = new BackendException(HttpStatusCode.Gone, null, "gone");
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        await Eventually(() => !_host.Active);
        Assert.DoesNotContain(_sent, e => e.Type == WsTypes.SessionEnd); // the server ended it already
    }

    [Fact]
    public async Task LockedScreenIsSkippedNotStreamed()
    {
        _quick.CaptureThrows = new CommandFailedException("SCREEN_UNAVAILABLE", "locked");
        await _host.OnRequestAsync(Request(), _config.Current.DeviceId, Send);
        await Task.Delay(300);
        Assert.True(_host.Active);
        Assert.Empty(_sink.Frames);
        _quick.CaptureThrows = null;
        await Eventually(() => !_sink.Frames.IsEmpty);
    }
}

internal sealed class FakeRemoteInput : IRemoteInput
{
    public readonly ConcurrentQueue<(int Monitor, SessionInputPayload Event)> Applied = new();
    public bool Result = true;
    public bool Apply(int monitorIndex, SessionInputPayload e)
    {
        Applied.Enqueue((monitorIndex, e));
        return Result;
    }
}

public sealed class RemoteInputTests : IDisposable
{
    private const string User = "8d3f2a10-55b2-4c3e-9a1d-2b7c4e6f8a90";
    private readonly TempDir _dir = new();
    private readonly AgentConfigStore _config;
    private readonly FakeRemoteInput _input = new();
    private readonly LiveViewHost _host;

    public RemoteInputTests()
    {
        _config = new AgentConfigStore(_dir.Combine("agent.json"));
        _config.Update(c =>
        {
            c.DeviceId = "6f1c2b9e-1c1a-4d7e-9a43-1f0c6f3a9b11";
            c.Permissions.Add(new DevicePermissionsPayload(User, [Permission.RemoteControl], false));
        });
        _host = new LiveViewHost(_config, new FakeQuick(), new FakeFrameSink(), new FakeNotifier(), NullLogger<LiveViewHost>.Instance, _input);
    }

    public void Dispose()
    {
        _host.Dispose();
        _dir.Dispose();
    }

    private Task Start(string id = "s1") => _host.OnRequestAsync(
        new SessionRequestPayload(id, User, SessionKind.Desktop, ConnectionMethod.Relay, [Permission.RemoteControl], [], 1),
        _config.Current.DeviceId, _ => Task.CompletedTask);

    private static SessionInputPayload Click(string id = "s1") => new(id, "mouse.click", X: 0.5, Y: 0.5, Button: "left");

    [Fact]
    public void RulesAllowOnlyTheListedInput()
    {
        Assert.True(InputRules.Valid(Click()));
        Assert.True(InputRules.Valid(new("s", "mouse.move", X: 0, Y: 1)));
        Assert.False(InputRules.Valid(new("s", "mouse.move", X: 1.5, Y: 0)));
        Assert.False(InputRules.Valid(new("s", "mouse.move", X: double.NaN, Y: 0)));
        Assert.False(InputRules.Valid(new("s", "mouse.click", X: 0.1, Y: 0.1, Button: "fourth")));
        Assert.True(InputRules.Valid(new("s", "mouse.button", Button: "right", Down: true)));
        Assert.False(InputRules.Valid(new("s", "mouse.button", Button: "left")));
        Assert.True(InputRules.Valid(new("s", "mouse.wheel", Dy: -360)));
        Assert.False(InputRules.Valid(new("s", "mouse.wheel", Dy: 5000)));
        Assert.True(InputRules.Valid(new("s", "key", Key: "C", Mods: ["CTRL"])));
        Assert.True(InputRules.Valid(new("s", "key", Key: "F12")));
        Assert.False(InputRules.Valid(new("s", "key", Key: "F13")));
        Assert.False(InputRules.Valid(new("s", "key", Key: "DELETE", Mods: ["CTRL", "WIN"])));
        Assert.False(InputRules.Valid(new("s", "key", Key: "PRINTSCREEN")));
        Assert.True(InputRules.Valid(new("s", "text", Text: "olá")));
        Assert.False(InputRules.Valid(new("s", "text", Text: new string('a', 257))));
        Assert.False(InputRules.Valid(new("s", "run", Text: "cmd")));
        Assert.Equal((ushort)0x0D, InputRules.Vk("ENTER"));
        Assert.Equal((ushort)0x7B, InputRules.Vk("F12"));
        Assert.Equal((ushort)'A', InputRules.Vk("A"));
    }

    [Fact]
    public async Task InputGoesOnlyToTheOpenSessionAndItsMonitor()
    {
        Assert.False(_host.OnInput(Click()));                // no session yet
        await Start();
        Assert.True(_host.OnInput(Click()));
        Assert.Equal(1, _input.Applied.Single().Monitor);
        Assert.False(_host.OnInput(Click("other")));          // another session id
        Assert.False(_host.OnInput(new("s1", "mouse.move", X: 2, Y: 0))); // invalid
        Assert.Single(_input.Applied);
    }

    [Fact]
    public async Task NoInputWhilePausedOrWithoutPermission()
    {
        await Start();
        _config.Update(c => c.Permissions.Clear());
        Assert.False(_host.OnInput(Click()));
        Assert.Empty(_input.Applied);
    }

    [Fact]
    public async Task EndingASessionReleasesAHeldButton()
    {
        await Start();
        Assert.True(_host.OnInput(new("s1", "mouse.button", Button: "left", Down: true)));
        _host.OnEnded("s1");
        var last = _input.Applied.Last().Event;
        Assert.Equal("mouse.button", last.T);
        Assert.False(last.Down);
    }
}

public class FrameTunerTests
{
    private static readonly TimeSpan Fast = TimeSpan.FromMilliseconds(60), Slow = TimeSpan.FromMilliseconds(400),
        Middle = TimeSpan.FromMilliseconds(180);

    [Fact]
    public void AutoStepsUpAfterThreeQuickFramesAndDownAfterTwoSlowOnes()
    {
        var t = new FrameTuner();
        Assert.Equal((1280, 55L), (t.Current.MaxSide, t.Current.Quality));
        t.Report(Fast); t.Report(Fast);
        Assert.Equal(FrameTuner.StartStep, t.Step);
        t.Report(Fast);
        Assert.Equal(1440, t.Current.MaxSide);
        t.Report(Slow); t.Report(Middle); t.Report(Slow); // a middle frame breaks the run
        Assert.Equal(1440, t.Current.MaxSide);
        t.Report(Slow);
        Assert.Equal(1280, t.Current.MaxSide);
        for (int i = 0; i < 20; i++) t.Report(Slow);
        Assert.Equal(800, t.Current.MaxSide); // never below the first step
        for (int i = 0; i < 30; i++) t.Report(Fast);
        Assert.Equal(1600, t.Current.MaxSide); // nor above the last (1920 is SHARP only)
    }

    [Fact]
    public void FixedModesIgnoreTimingAndUnknownModesMeanAuto()
    {
        var t = new FrameTuner { Mode = FrameTuner.Fast };
        for (int i = 0; i < 10; i++) t.Report(Slow);
        Assert.Equal((960, 42L), (t.Current.MaxSide, t.Current.Quality));
        t.Mode = FrameTuner.Sharp;
        Assert.Equal(1920, t.Current.MaxSide);
        t.Mode = "whatever";
        Assert.Equal(FrameTuner.Auto, t.Mode);
        Assert.Equal(1280, t.Current.MaxSide);
        Assert.True(t.Current.MinInterval >= TimeSpan.FromMilliseconds(33)); // ≤ 30 fps
    }
}

public class BoxScalerTests
{
    [Fact]
    public unsafe void DownscaleAveragesEachBlockOfPixels()
    {
        // 4x2 BGRX source → 2x1: each output pixel is the average of a 2x2 block.
        uint[] src =
        [
            0x000000, 0x0000FF, 0x00FF00, 0x00FF00,
            0x0000FF, 0x000000, 0x00FF00, 0x00FF00,
        ];
        var dst = new uint[2];
        fixed (uint* s = src) fixed (uint* d = dst)
            BoxScaler.Scale((byte*)s, 4, 2, 16, (byte*)d, 2, 1, 8);
        Assert.Equal(0x00007Fu, dst[0]); // two blue-255 pixels and two black ones → 127
        Assert.Equal(0x00FF00u, dst[1]);
    }

    [Fact]
    public unsafe void SameSizeCopiesAndOddRatiosStayInsideTheSource()
    {
        uint[] src = [0x112233, 0x445566, 0x778899];
        var same = new uint[3];
        fixed (uint* s = src) fixed (uint* d = same) BoxScaler.Scale((byte*)s, 3, 1, 12, (byte*)d, 3, 1, 12);
        Assert.Equal(src, same);
        var two = new uint[2];
        fixed (uint* s = src) fixed (uint* d = two) BoxScaler.Scale((byte*)s, 3, 1, 12, (byte*)d, 2, 1, 8);
        Assert.Equal(0x112233u, two[0]);
        Assert.Equal(0x5D6E7Fu, two[1]); // average of the last two (truncated)
    }
}

public class VideoTunerTests
{
    private static readonly TimeSpan Quick = TimeSpan.FromMilliseconds(5), Waited = TimeSpan.FromMilliseconds(80);

    private static void Frames(VideoTuner t, int count, int waitedEvery)
    {
        for (int i = 0; i < count; i++) t.Report(waitedEvery > 0 && i % waitedEvery == 0 ? Waited : Quick);
    }

    [Fact]
    public void AutoStepsDownWhenThePhoneLagsAndBackUpWhenCalm()
    {
        var t = new VideoTuner();
        Assert.Equal(1920, t.Current.MaxSide);
        Assert.Equal(60, t.Current.Fps);
        Frames(t, VideoTuner.Window, waitedEvery: 10); // 10 % waited: stays
        Assert.Equal(1920, t.Current.MaxSide);
        Frames(t, VideoTuner.Window, waitedEvery: 2); // half waited: one step down
        Assert.Equal(1600, t.Current.MaxSide);
        Frames(t, VideoTuner.Window * 2, waitedEvery: 1);
        Assert.Equal(1280, t.Current.MaxSide);
        Frames(t, VideoTuner.Window, waitedEvery: 1);
        Assert.Equal(1280, t.Current.MaxSide); // never below the first step
        Frames(t, VideoTuner.CalmFramesToStepUp - VideoTuner.Window, waitedEvery: 0);
        Assert.Equal(1280, t.Current.MaxSide);
        Frames(t, VideoTuner.Window, waitedEvery: 0); // 10 s calm
        Assert.Equal(1600, t.Current.MaxSide);
    }

    [Fact]
    public void SharpAndFastAreFixed()
    {
        var t = new VideoTuner { Mode = "SHARP" };
        Assert.Equal(new PCLink.Agent.Commands.VideoSettings(1920, 16_000_000, 60), t.Current);
        Frames(t, VideoTuner.Window * 3, waitedEvery: 1);
        Assert.Equal(1920, t.Current.MaxSide);
        t.Mode = "FAST";
        Assert.Equal(1280, t.Current.MaxSide);
        t.Mode = "nonsense";
        Assert.Equal("AUTO", t.Mode);
    }
}

public class AnnexBTests
{
    [Fact]
    public void KeyUnitsAreThoseWithAnIdrSlice()
    {
        Assert.True(AnnexB.HasIdr([0, 0, 0, 1, 0x09, 0x10, 0, 0, 0, 1, 0x67, 1, 2, 0, 0, 1, 0x68, 3, 0, 0, 1, 0x65, 0x88]));
        Assert.False(AnnexB.HasIdr([0, 0, 0, 1, 0x09, 0x30, 0, 0, 1, 0x41, 0x9A, 0x65]));
        Assert.False(AnnexB.HasIdr([1, 2, 3]));
    }

    [Fact]
    public void SizesAreEvenAndKeepTheAspect()
    {
        Assert.Equal((1920, 1080), AnnexB.Fit(1920, 1080, 1920));
        Assert.Equal((1280, 720), AnnexB.Fit(2560, 1440, 1280));
        Assert.Equal((1280, 532), AnnexB.Fit(3440, 1431, 1280));
        Assert.Equal((1366, 768), AnnexB.Fit(1366, 768, 1920)); // never scaled up
    }
}

/// <summary>Runs on a real PC only (PCLINK_HW_TESTS=1): the GPU encoder opens, starts with a key unit, closes cleanly.</summary>
[Collection("hardware video")] // one capture of a monitor at a time
public class HardwareVideoTests
{
    [Fact]
    public void GpuEncoderStartsWithAKeyUnit()
    {
        if (Environment.GetEnvironmentVariable("PCLINK_HW_TESTS") != "1") return;
        var factory = new MediaFoundationVideoFactory();
        Assert.True(factory.Available);
        for (int round = 0; round < 2; round++) // twice: a second session must open after the first closed
        {
            using var source = factory.Open(0, new VideoSettings(1280, 4_000_000, 60));
            EncodedUnit? first = null;
            for (int i = 0; i < 20 && first is null; i++) first = source.Next(TimeSpan.FromMilliseconds(100));
            Assert.NotNull(first);
            Assert.True(first!.Key);
            Assert.Equal(1280, Math.Max(first.Width, first.Height));
            Assert.Equal(0, first.Width % 2);
            Console.WriteLine($"{source.Name}: {first.Width}x{first.Height}, key unit {first.Data.Length / 1024} KB");
        }
    }
}

/// <summary>Measurement on a real PC (PCLINK_HW_TESTS=1): the rate stays near 60 a second, still screen or not (1.0.1).</summary>
[Collection("hardware video")] // one capture of a monitor at a time
public class HardwareVideoRateTests(Xunit.Abstractions.ITestOutputHelper output)
{
    [Fact]
    public void GpuEncoderRate()
    {
        if (Environment.GetEnvironmentVariable("PCLINK_HW_TESTS") != "1") return;
        int monitors = Math.Min(2, new WindowsQuickActions().ListMonitors().Monitors.Count);
        for (int monitor = 0; monitor < monitors; monitor++)
        {
            using var source = new MediaFoundationVideoFactory().Open(monitor, new VideoSettings(1920, 10_000_000, 60));
            var e = (H264ScreenEncoder)source;
            using var me = System.Diagnostics.Process.GetCurrentProcess();
            for (int second = 0; second < 8; second++)
            {
                var sw = System.Diagnostics.Stopwatch.StartNew();
                var cpu = me.TotalProcessorTime;
                int units = 0, changed = e.StatFrames;
                long bytes = 0;
                while (sw.Elapsed < TimeSpan.FromSeconds(1))
                    if (source.Next(TimeSpan.FromMilliseconds(100)) is { } u) { units++; bytes += u.Data.Length; }
                me.Refresh();
                output.WriteLine($"monitor {monitor + 1} s{second + 1}: {units} units/s, {bytes * 8 / 1e6:F2} Mbps, {e.StatFrames - changed} screen changes, {(me.TotalProcessorTime - cpu).TotalMilliseconds / 10:F0}% of a core ({source.Name})");
                if (second > 0) Assert.InRange(units, 50, 90);
            }
        }
    }
}

/// <summary>Runs on a real PC only (PCLINK_HW_TESTS=1): loopback hears a Windows sound while it plays, then nothing.</summary>
public class HardwareAudioTests
{
    [Fact]
    public void LoopbackHearsWhatThePcPlays()
    {
        if (Environment.GetEnvironmentVariable("PCLINK_HW_TESTS") != "1") return;
        var factory = new WasapiLoopbackFactory();
        Assert.True(factory.Available);
        using var source = factory.Open();
        source.Next(TimeSpan.FromMilliseconds(100)); // starts the stream
        using var player = System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("powershell",
            "-NoProfile -Command (New-Object Media.SoundPlayer 'C:/Windows/Media/Alarm01.wav').PlaySync()") { CreateNoWindow = true })!;
        long bytes = 0;
        int rate = 0, channels = 0;
        var until = DateTime.UtcNow.AddSeconds(4);
        while (DateTime.UtcNow < until)
        {
            var c = source.Next(TimeSpan.FromMilliseconds(40));
            if (c is null) continue;
            bytes += c.Pcm.Length;
            (rate, channels) = (c.Rate, c.Channels);
            Assert.Equal(0, c.Pcm.Length % (2 * c.Channels));
        }
        player.Kill();
        Console.WriteLine($"loopback: {bytes} bytes at {rate} Hz, {channels} ch");
        Assert.True(bytes > rate * channels * 2 / 2, $"only {bytes} bytes"); // at least half a second of sound
    }
}
