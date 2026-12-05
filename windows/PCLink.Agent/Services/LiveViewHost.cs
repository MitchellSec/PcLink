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
}

public sealed class BackendLiveFrameSink(BackendClient backend, DeviceTokenProvider tokens) : ILiveFrameSink
{
    public async Task UploadAsync(string sessionId, CapturedImage frame, CancellationToken ct)
    {
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        await backend.UploadFrameAsync(token, sessionId, frame.Jpeg, frame.Width, frame.Height, ct).ConfigureAwait(false);
    }
}

/// <summary>
/// The PC side of the view-only live screen (0.6.0): decides on <c>session.request</c>, then captures the chosen
/// monitor and uploads frames until the session ends. One session at a time. The person at the PC is always told
/// (a Windows notice when it starts and ends, the tray tooltip and a tray item to stop it while it runs).
/// </summary>
public sealed class LiveViewHost : IDisposable
{
    public const int FrameMaxSide = 1280;
    public const long FrameQuality = 55;
    /// <summary>At most ~8 frames per second; the server's back-pressure usually keeps it lower.</summary>
    internal static readonly TimeSpan MinFrameInterval = TimeSpan.FromMilliseconds(125);
    private const int MaxUploadFailures = 5;

    private readonly AgentConfigStore _config;
    private readonly IQuickActions _quick;
    private readonly ILiveFrameSink _sink;
    private readonly IUserNotifier _notifier;
    private readonly IRemoteInput _input;
    private readonly HashSet<string> _buttonsDown = [];
    private readonly ILogger<LiveViewHost> _log;
    private readonly object _gate = new();
    private Running? _current;

    private sealed record Running(string SessionId, string? UserId, int Monitor, CancellationTokenSource Cts, Func<WsEnvelope, Task> Send)
    {
        public Task Loop { get; set; } = Task.CompletedTask;
    }

    public LiveViewHost(AgentConfigStore config, IQuickActions quick, ILiveFrameSink sink, IUserNotifier notifier, ILogger<LiveViewHost> log,
        IRemoteInput? input = null)
    {
        _input = input ?? new WindowsRemoteInput();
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
        await SendQuietly(send, WsEnvelope.Create(WsTypes.SessionAccept, new SessionDecisionPayload(req.SessionId, null), deviceId)).ConfigureAwait(false);
        _notifier.Notify(Pt ? "Seu celular está vendo a tela" : "Your phone is viewing the screen",
            Pt ? "Ele também pode usar o mouse e o teclado. Para parar, use o ícone do PC Link perto do relógio."
               : "It can also use the mouse and keyboard. To stop it, use the PC Link icon next to the clock.");
        run.Loop = Task.Run(() => FrameLoopAsync(run, deviceId));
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
        while (!ct.IsCancellationRequested)
        {
            clock.Restart();
            try
            {
                var frame = _quick.CaptureFrame(run.Monitor, FrameMaxSide, FrameQuality);
                await _sink.UploadAsync(run.SessionId, frame, ct).ConfigureAwait(false);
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
            var left = MinFrameInterval - clock.Elapsed;
            if (left > TimeSpan.Zero) await DelayQuietly(left, ct).ConfigureAwait(false);
        }
    }

    private static async Task DelayQuietly(TimeSpan delay, CancellationToken ct)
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
