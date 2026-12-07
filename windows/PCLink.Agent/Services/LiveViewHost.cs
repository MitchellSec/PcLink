using System.Diagnostics;
using System.Globalization;
using System.Net;
using Microsoft.Extensions.Logging;
using PCLink.Agent.Commands;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Services;

/// <summary>Where live-view frames go: the backend's frame path for the session.</summary>
public interface ILiveFrameSink
{
    Task UploadAsync(string sessionId, CapturedImage frame, CancellationToken ct);
    Task UploadVideoAsync(string sessionId, EncodedUnit unit, CancellationToken ct);
    Task UploadAudioAsync(string sessionId, AudioChunk chunk, CancellationToken ct);
    /// <summary>AAC (0.9.6): whole ADTS frames.</summary>
    Task UploadAacAsync(string sessionId, byte[] adts, int rate, int channels, CancellationToken ct);
}

public sealed class BackendLiveFrameSink(BackendClient backend, DeviceTokenProvider tokens) : ILiveFrameSink
{
    public async Task UploadAsync(string sessionId, CapturedImage frame, CancellationToken ct)
    {
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        await backend.UploadFrameAsync(token, sessionId, frame.Jpeg, frame.Width, frame.Height, ct).ConfigureAwait(false);
    }

    public async Task UploadVideoAsync(string sessionId, EncodedUnit unit, CancellationToken ct)
    {
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        await backend.UploadVideoAsync(token, sessionId, unit.Data, unit.Key, unit.Width, unit.Height, ct).ConfigureAwait(false);
    }

    public async Task UploadAudioAsync(string sessionId, AudioChunk chunk, CancellationToken ct)
    {
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        await backend.UploadAudioAsync(token, sessionId, chunk.Pcm, chunk.Rate, chunk.Channels, ct).ConfigureAwait(false);
    }

    public async Task UploadAacAsync(string sessionId, byte[] adts, int rate, int channels, CancellationToken ct)
    {
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        await backend.UploadAudioAsync(token, sessionId, adts, rate, channels, ct, "AAC").ConfigureAwait(false);
    }
}

/// <summary>
/// The PC side of the live screen (view 0.6.0, control 0.7.0, adaptive quality 0.8.0, H.264 video 0.9.0, sound 0.9.1): decides on <c>session.request</c>, then captures the chosen
/// monitor and uploads frames until the session ends. One session at a time. The person at the PC is always told
/// (a Windows notice when it starts and ends, the tray tooltip and a tray item to stop it while it runs).
/// </summary>
public sealed class LiveViewHost : IDisposable
{
    /// <summary>How long to wait before looking again when the screen did not change.</summary>
    internal static readonly TimeSpan UnchangedRecheck = TimeSpan.FromMilliseconds(100);
    private const int MaxUploadFailures = 5;
    /// <summary>How much sound goes in one upload: short enough to stay close to the picture.</summary>
    internal static readonly TimeSpan AudioChunkTime = TimeSpan.FromMilliseconds(40);

    private readonly AgentConfigStore _config;
    private readonly IQuickActions _quick;
    private readonly ILiveFrameSink _sink;
    private readonly IUserNotifier _notifier;
    private readonly IRemoteInput _input;
    private readonly IFrameSourceFactory _sources;
    private readonly IVideoEncoderFactory _video;
    private readonly IAudioSourceFactory _audio;
    private readonly IAudioEncoderFactory _aac;
    private readonly HashSet<string> _buttonsDown = [];
    private readonly ILogger<LiveViewHost> _log;
    private readonly object _gate = new();
    private Running? _current;

    private sealed record Running(string SessionId, string? UserId, int Monitor, CancellationTokenSource Cts, Func<WsEnvelope, Task> Send)
    {
        public Task Loop { get; set; } = Task.CompletedTask;
        public Task Audio { get; set; } = Task.CompletedTask;
        public FrameTuner Tuner { get; } = new();
        public VideoTuner Video { get; } = new();
    }

    public LiveViewHost(AgentConfigStore config, IQuickActions quick, ILiveFrameSink sink, IUserNotifier notifier, ILogger<LiveViewHost> log,
        IRemoteInput? input = null, IFrameSourceFactory? sources = null, IVideoEncoderFactory? video = null, IAudioSourceFactory? audio = null,
        IAudioEncoderFactory? aac = null)
    {
        _aac = aac ?? new NoAudioEncoderFactory();
        _audio = audio ?? new NoAudioSourceFactory();
        _video = video ?? new NoVideoEncoderFactory();
        _input = input ?? new WindowsRemoteInput();
        _sources = sources ?? new QuickFrameSourceFactory(quick);
        _config = config;
        _quick = quick;
        _sink = sink;
        _notifier = notifier;
        _log = log;
        _config.Changed += OnConfigChanged;
    }

    /// <summary>Raised when a session starts or stops (the tray updates its item and tooltip).</summary>
    public event Action? Changed;

    public string? ActiveSessionId { get { lock (_gate) return _current?.SessionId; } }
    public bool Active => ActiveSessionId is not null;
    internal Task CurrentLoop { get { lock (_gate) return _current?.Loop ?? Task.CompletedTask; } }
    internal Task CurrentAudio { get { lock (_gate) return _current?.Audio ?? Task.CompletedTask; } }

    private static bool Pt => CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "pt";

    internal async Task OnRequestAsync(SessionRequestPayload req, string? deviceId, Func<WsEnvelope, Task> send)
    {
        var (accept, reason) = SessionPolicy.DecideView(req, _config.Current);
        if (!accept)
        {
            _log.LogInformation("Live view {Session} refused: {Reason}", req.SessionId, reason);
            await SendQuietly(send, WsEnvelope.Create(WsTypes.SessionReject, new SessionDecisionPayload(req.SessionId, reason), deviceId)).ConfigureAwait(false);
            return;
        }
        Stop(null, notify: false); // the server already ended (REPLACED) any previous one
        var run = new Running(req.SessionId, req.UserId, Math.Clamp(req.MonitorIndex ?? 0, 0, 15), new CancellationTokenSource(), send);
        lock (_gate) _current = run;
        // H.264 when the phone can play it and this PC has a hardware encoder (0.9.0); JPEG frames otherwise.
        bool video = req.Video?.Contains("H264") == true && _video.Available;
        // The PC's sound too when the phone can play it and the default playback device can be captured (0.9.1).
        // Compressed (AAC, 0.9.6) when the phone can play it and Windows has the encoder, else PCM.
        string? audioCodec = !_audio.Available ? null
            : req.Audio?.Contains("AAC") == true && _aac.Available ? "AAC"
            : req.Audio?.Contains("PCM16") == true ? "PCM16" : null;
        bool audio = audioCodec is not null;
        await SendQuietly(send, WsEnvelope.Create(WsTypes.SessionAccept,
            new SessionDecisionPayload(req.SessionId, null, video ? "H264" : null, audioCodec), deviceId)).ConfigureAwait(false);
        _notifier.Notify(Pt ? "Seu celular está vendo a tela" : "Your phone is viewing the screen",
            audio
                ? (Pt ? "Ele também ouve o som do PC e pode usar o mouse e o teclado. Para parar, use o ícone do PC Link perto do relógio."
                      : "It also hears the PC's sound and can use the mouse and keyboard. To stop it, use the PC Link icon next to the clock.")
                : (Pt ? "Ele também pode usar o mouse e o teclado. Para parar, use o ícone do PC Link perto do relógio."
                      : "It can also use the mouse and keyboard. To stop it, use the PC Link icon next to the clock."));
        run.Loop = Task.Run(() => video ? VideoLoopAsync(run, deviceId) : FrameLoopAsync(run, deviceId));
        if (audio) run.Audio = Task.Run(() => AudioLoopAsync(run, audioCodec == "AAC"));
        Changed?.Invoke();
    }

    /// <summary>
    /// <c>session.input</c> relayed from the phone (0.7.0). Applied only to the session on screen, never while paused or
    /// without REMOTE_CONTROL in this PC's own copy of the permissions, and only if it passes <see cref="InputRules"/>.
    /// </summary>
    internal bool OnInput(SessionInputPayload e)
    {
        int monitor;
        string? userId;
        lock (_gate)
        {
            if (_current is null || _current.SessionId != e.SessionId) return false;
            monitor = _current.Monitor;
            userId = _current.UserId;
        }
        var cfg = _config.Current;
        var known = cfg.Permissions.FirstOrDefault(p => p.UserId == userId);
        if (cfg.RemoteAccessPaused || known is null || !known.Permissions.Contains(Permission.RemoteControl) || !InputRules.Valid(e)) return false;
        bool ok = _input.Apply(monitor, e);
        if (e.T == "mouse.button")
            lock (_gate) { if (e.Down == true) _buttonsDown.Add(e.Button ?? "left"); else _buttonsDown.Remove(e.Button ?? "left"); }
        if (!ok) _log.LogDebug("Input {Type} was not applied (secure desktop or no monitor)", e.T);
        return ok;
    }

    /// <summary><c>session.quality</c> relayed from the phone (0.8.0): AUTO, SHARP or FAST for the session on screen.</summary>
    internal bool OnQuality(SessionQualityPayload q)
    {
        lock (_gate)
        {
            if (_current is null || _current.SessionId != q.SessionId) return false;
            _current.Tuner.Mode = q.Quality;
            _current.Video.Mode = q.Quality;
            return true;
        }
    }

    internal string? CurrentQuality { get { lock (_gate) return _current?.Tuner.Mode; } }

    /// <summary><c>session.ended</c> from the server (phone left, timeout, pause, permission revoked…).</summary>
    internal void OnEnded(string sessionId)
    {
        if (ActiveSessionId == sessionId) Stop(null, notify: true);
    }

    /// <summary>The connection to the server dropped: frames cannot go anywhere.</summary>
    internal void OnDisconnected() => Stop(null, notify: true);

    /// <summary>The person at the PC stops it (tray), or the PC paused remote access.</summary>
    public void StopFromPc() => Stop("PC_ENDED", notify: true);

    private void OnConfigChanged()
    {
        if (_config.Current.RemoteAccessPaused && Active) StopFromPc();
    }

    private void Stop(string? tellServer, bool notify)
    {
        Running? run;
        lock (_gate)
        {
            run = _current;
            _current = null;
        }
        if (run is null) return;
        run.Cts.Cancel();
        ReleaseButtons(run.Monitor);
        if (tellServer is not null)
            _ = SendQuietly(run.Send, WsEnvelope.Create(WsTypes.SessionEnd, new SessionEndPayload(run.SessionId, tellServer), _config.Current.DeviceId));
        if (notify)
            _notifier.Notify(Pt ? "Visualização da tela encerrada" : "Screen viewing ended",
                Pt ? "O celular não está mais vendo a tela." : "The phone is no longer viewing the screen.");
        Changed?.Invoke();
    }

    /// <summary>A drag interrupted by the end of the session must not leave a mouse button held down.</summary>
    private void ReleaseButtons(int monitor)
    {
        List<string> held;
        lock (_gate) { held = [.. _buttonsDown]; _buttonsDown.Clear(); }
        foreach (var b in held)
        {
            try { _input.Apply(monitor, new SessionInputPayload("", "mouse.button", Button: b, Down: false)); }
            catch (Exception ex) when (ex is not OutOfMemoryException) { _log.LogDebug("Could not release {Button}: {Message}", b, ex.Message); }
        }
    }

    private async Task FrameLoopAsync(Running run, string? deviceId)
    {
        var ct = run.Cts.Token;
        int failures = 0;
        var clock = new Stopwatch();
        byte[]? last = null;
        string? lastMode = null;
        IFrameSource? source = null;
        int sent = 0;
        var rate = Stopwatch.StartNew();
        try
        {
        while (!ct.IsCancellationRequested)
        {
            clock.Restart();
            var (maxSide, quality, minInterval) = run.Tuner.Current;
            try
            {
                if (source is null)
                {
                    source = _sources.Open(run.Monitor);
                    _log.LogInformation("Live view {Session} captures with {Source}", run.SessionId, source.GetType().Name);
                }
                // Null: the screen did not change (the source already waited for it), so nothing to send.
                var frame = source.Next(maxSide, quality, UnchangedRecheck);
                if (frame is null) continue;
                // Same bytes as the last frame and same settings: the screen did not change, nothing to send.
                if (last is not null && lastMode == run.Tuner.Mode && frame.Jpeg.AsSpan().SequenceEqual(last))
                {
                    await DelayQuietly(UnchangedRecheck, ct).ConfigureAwait(false);
                    continue;
                }
                await _sink.UploadAsync(run.SessionId, frame, ct).ConfigureAwait(false);
                run.Tuner.Report(clock.Elapsed);
                sent++;
                if (rate.Elapsed >= TimeSpan.FromSeconds(10))
                {
                    _log.LogInformation("Live view {Session}: {Fps:F1} frames/s sent, {Width}x{Height}, {Kb} KB, mode {Mode}",
                        run.SessionId, sent / rate.Elapsed.TotalSeconds, frame.Width, frame.Height, frame.Jpeg.Length / 1024, run.Tuner.Mode);
                    sent = 0;
                    rate.Restart();
                }
                last = frame.Jpeg;
                lastMode = run.Tuner.Mode;
                failures = 0;
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested) { break; }
            catch (BackendException ex) when (ex.Status is HttpStatusCode.Gone or HttpStatusCode.NotFound)
            {
                _log.LogInformation("Live view {Session} is over on the server", run.SessionId);
                if (ActiveSessionId == run.SessionId) Stop(null, notify: true);
                break;
            }
            catch (CommandFailedException ex) when (ex.Code == "SCREEN_UNAVAILABLE")
            {
                // Locked screen or a secure prompt: never captured. Try again in a moment.
                await DelayQuietly(TimeSpan.FromSeconds(1), ct).ConfigureAwait(false);
                continue;
            }
            catch (CommandFailedException ex)
            {
                _log.LogInformation("Live view {Session} stopped: {Message}", run.SessionId, ex.Message);
                if (ActiveSessionId == run.SessionId) Stop("CAPTURE_FAILED", notify: true);
                break;
            }
            catch (Exception ex) when (ex is not OutOfMemoryException)
            {
                if (++failures >= MaxUploadFailures)
                {
                    _log.LogWarning("Live view {Session} stopped after repeated errors: {Message}", run.SessionId, ex.Message);
                    if (ActiveSessionId == run.SessionId) Stop("UPLOAD_FAILED", notify: true);
                    break;
                }
                await DelayQuietly(TimeSpan.FromSeconds(1), ct).ConfigureAwait(false);
                continue;
            }
            var left = minInterval - clock.Elapsed;
            if (left > TimeSpan.Zero) await DelayQuietly(left, ct).ConfigureAwait(false);
        }
        }
        finally { source?.Dispose(); }
    }

    /// <summary>
    /// H.264 (0.9.0): captures and encodes about 60 frames per second (1.0.1: also while the screen is still) and uploads each unit; the upload
    /// returns when the phone keeps up. A size or bitrate change reopens the encoder (it starts with a key unit). When
    /// the encoder cannot open or fails, the session goes on with JPEG frames (the server tells the phone).
    /// </summary>
    private async Task VideoLoopAsync(Running run, string? deviceId)
    {
        var ct = run.Cts.Token;
        int failures = 0, sent = 0;
        long bytes = 0;
        var rate = Stopwatch.StartNew();
        var step = new Stopwatch();
        double nextMs = 0, uploadMs = 0, encodeMs = 0;
        // One upload runs while the next frame is captured and encoded; awaiting it before the next keeps one in flight.
        Task<TimeSpan>? inFlight = null;
        async Task<TimeSpan> UploadTimed(EncodedUnit u)
        {
            var sw = Stopwatch.StartNew();
            await _sink.UploadVideoAsync(run.SessionId, u, ct).ConfigureAwait(false);
            return sw.Elapsed;
        }
        async Task FinishUpload()
        {
            if (inFlight is null) return;
            var t = inFlight;
            inFlight = null;
            var took = await t.ConfigureAwait(false);
            run.Video.Report(took);
            uploadMs += took.TotalMilliseconds;
        }
        IVideoSource? source = null;
        VideoSettings? opened = null;
        try
        {
            while (!ct.IsCancellationRequested)
            {
                var want = run.Video.Current;
                try
                {
                    if (source is null || want != opened)
                    {
                        source?.Dispose();
                        source = null;
                        source = _video.Open(run.Monitor, want);
                        opened = want;
                        _log.LogInformation("Live view {Session} sends H.264 with {Encoder}: {Side} px, {Mbps} Mbps, {Fps} fps",
                            run.SessionId, source.Name, want.MaxSide, want.Bitrate / 1_000_000, want.Fps);
                    }
                    // No sleeping here: the capture follows the monitor refresh and the source keeps to the frame rate.
                    step.Restart();
                    var unit = source.Next(UnchangedRecheck);
                    if (unit is null)
                    {
                        if (inFlight is { IsCompleted: true }) await FinishUpload().ConfigureAwait(false);
                        continue;
                    }
                    nextMs += step.Elapsed.TotalMilliseconds;
                    encodeMs += source.LastEncode.TotalMilliseconds;
                    await FinishUpload().ConfigureAwait(false);
                    inFlight = UploadTimed(unit);
                    sent++;
                    bytes += unit.Data.Length;
                    if (rate.Elapsed >= TimeSpan.FromSeconds(10))
                    {
                        _log.LogInformation("Live view {Session}: {Fps:F1} frames/s sent, {Width}x{Height}, {Mbps:F1} Mbps, mode {Mode}; per frame: capture+encode {Next:F1} ms (encode {Enc:F1} ms), upload {Up:F1} ms",
                            run.SessionId, sent / rate.Elapsed.TotalSeconds, unit.Width, unit.Height,
                            bytes * 8 / rate.Elapsed.TotalSeconds / 1e6, run.Video.Mode, nextMs / sent, encodeMs / sent, uploadMs / sent);
                        nextMs = uploadMs = encodeMs = 0;
                        sent = 0;
                        bytes = 0;
                        rate.Restart();
                    }
                    failures = 0;
                }
                catch (OperationCanceledException) when (ct.IsCancellationRequested) { break; }
                catch (BackendException ex) when (ex.Status is HttpStatusCode.Gone or HttpStatusCode.NotFound)
                {
                    _log.LogInformation("Live view {Session} is over on the server", run.SessionId);
                    if (ActiveSessionId == run.SessionId) Stop(null, notify: true);
                    return;
                }
                catch (CommandFailedException ex) when (ex.Code == "SCREEN_UNAVAILABLE")
                {
                    await DelayQuietly(TimeSpan.FromSeconds(1), ct).ConfigureAwait(false);
                }
                catch (CommandFailedException ex)
                {
                    _log.LogInformation("Live view {Session} stopped: {Message}", run.SessionId, ex.Message);
                    if (ActiveSessionId == run.SessionId) Stop("CAPTURE_FAILED", notify: true);
                    return;
                }
                catch (Exception ex) when ((ex is BackendException b && b.Status != HttpStatusCode.Conflict) || ex is HttpRequestException
                                           || (ex is TaskCanceledException && !ct.IsCancellationRequested))
                {
                    if (++failures >= MaxUploadFailures)
                    {
                        _log.LogWarning("Live view {Session} stopped after repeated errors: {Message}", run.SessionId, ex.Message);
                        if (ActiveSessionId == run.SessionId) Stop("UPLOAD_FAILED", notify: true);
                        return;
                    }
                    await DelayQuietly(TimeSpan.FromSeconds(1), ct).ConfigureAwait(false);
                }
                catch (Exception ex) when (ex is not OutOfMemoryException)
                {
                    // The encoder could not open or broke: carry on with JPEG frames.
                    _log.LogWarning("Live view {Session}: H.264 unavailable ({Message}), sending JPEG frames", run.SessionId, ex.Message);
                    source?.Dispose();
                    source = null;
                    await FrameLoopAsync(run, deviceId).ConfigureAwait(false);
                    return;
                }
            }
        }
        finally { source?.Dispose(); }
    }

    /// <summary>
    /// Sends the PC's sound in ~40 ms chunks while the session runs (0.9.1). Sound problems never end the session:
    /// the picture goes on without it.
    /// </summary>
    private async Task AudioLoopAsync(Running run, bool aac = false)
    {
        var ct = run.Cts.Token;
        int failures = 0;
        IAudioSource? source = null;
        IAudioEncoder? encoder = null;
        (int Rate, int Channels) encoderFormat = default;
        try
        {
            source = _audio.Open();
            _log.LogInformation("Live view {Session} sends the PC's sound", run.SessionId);
            while (!ct.IsCancellationRequested)
            {
                var chunk = source.Next(AudioChunkTime);
                if (chunk is null) continue; // nothing plays
                byte[]? adts = null;
                if (aac)
                {
                    var fit = PcmConvert.ForAac(chunk);
                    if (fit is null) { _log.LogWarning("Live view {Session}: no AAC for {Rate} Hz", run.SessionId, chunk.Rate); return; }
                    if (encoder is null || encoderFormat != (fit.Rate, fit.Channels))
                    {
                        encoder?.Dispose();
                        encoder = _aac.Open(fit.Rate, fit.Channels);
                        encoderFormat = (fit.Rate, fit.Channels);
                    }
                    adts = encoder.Encode(fit);
                    if (adts.Length == 0) continue; // the encoder is still filling its first frame
                }
                try
                {
                    if (adts is not null) await _sink.UploadAacAsync(run.SessionId, adts, encoderFormat.Rate, encoderFormat.Channels, ct).ConfigureAwait(false);
                    else await _sink.UploadAudioAsync(run.SessionId, chunk, ct).ConfigureAwait(false);
                    failures = 0;
                }
                catch (OperationCanceledException) when (ct.IsCancellationRequested) { break; }
                catch (BackendException ex) when (ex.Status is HttpStatusCode.Gone or HttpStatusCode.NotFound or HttpStatusCode.Conflict)
                {
                    return; // the session is over, or the server has no sound for it
                }
                catch (Exception ex) when (ex is BackendException or HttpRequestException or TaskCanceledException)
                {
                    if (++failures >= MaxUploadFailures)
                    {
                        _log.LogWarning("Live view {Session}: sound stopped after repeated errors: {Message}", run.SessionId, ex.Message);
                        return;
                    }
                }
            }
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            _log.LogWarning("Live view {Session}: sound unavailable ({Message})", run.SessionId, ex.Message);
        }
        finally { source?.Dispose(); encoder?.Dispose(); }
    }

    private static async Task DelayQuietly(
TimeSpan delay, CancellationToken ct)
    {
        try { await Task.Delay(delay, ct).ConfigureAwait(false); } catch (OperationCanceledException) { }
    }

    private async Task SendQuietly(Func<WsEnvelope, Task> send, WsEnvelope env)
    {
        try { await send(env).ConfigureAwait(false); }
        catch (Exception ex) when (ex is not OutOfMemoryException) { _log.LogDebug("Could not send {Type}: {Message}", env.Type, ex.Message); }
    }

    public void Dispose()
    {
        _config.Changed -= OnConfigChanged;
        Stop(null, notify: false);
    }
}
