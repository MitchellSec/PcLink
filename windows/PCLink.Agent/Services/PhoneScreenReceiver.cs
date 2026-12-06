using System.Globalization;
using System.Net;
using Microsoft.Extensions.Logging;

namespace PCLink.Agent.Services;

/// <summary>One frame of the phone's screen (0.11.0).</summary>
public sealed record PhoneFrame(long Seq, int Width, int Height, byte[] Jpeg);

/// <summary>What the PC Link page shows in its "Celular" tab.</summary>
public sealed record PhoneScreenStatus(bool Active, string? PhoneName, long Seq, int Width, int Height);

/// <summary>Where the phone's frames come from (the server; a fake in tests).</summary>
public interface IPhoneScreenSource
{
    /// <summary>Null when no newer frame came in time. Throws <see cref="BackendException"/> 404/410 once the session ended.</summary>
    Task<PhoneFrame?> NextAsync(string sessionId, long after, CancellationToken ct);
    Task StopAsync(string sessionId, CancellationToken ct);
}

public sealed class BackendPhoneScreenSource(BackendClient backend, DeviceTokenProvider tokens) : IPhoneScreenSource
{
    public async Task<PhoneFrame?> NextAsync(string sessionId, long after, CancellationToken ct) =>
        await backend.NextPhoneFrameAsync(await tokens.GetTokenAsync(ct).ConfigureAwait(false), sessionId, after, ct).ConfigureAwait(false);

    public async Task StopAsync(string sessionId, CancellationToken ct) =>
        await backend.StopPhoneScreenAsync(await tokens.GetTokenAsync(ct).ConfigureAwait(false), sessionId, ct).ConfigureAwait(false);
}

/// <summary>
/// Phone screen on the PC (PROTOCOL.md: Phone screen on the PC, 0.11.0). View only: the PC never sends anything to the
/// phone but "stop". The newest frame is kept in memory for the PC Link page and never written to disk.
/// </summary>
public sealed class PhoneScreenReceiver(IPhoneScreenSource source, IUserNotifier notifier, ILogger<PhoneScreenReceiver> log)
{
    private const int MaxFailures = 5;
    private readonly object _gate = new();
    private string? _sessionId;
    private string? _name;
    private PhoneFrame? _frame;
    private CancellationTokenSource? _pull;
    private TaskCompletionSource _changed = new(TaskCreationOptions.RunContinuationsAsynchronously);

    /// <summary>Raised when a phone starts showing its screen (the page opens if it is not already open).</summary>
    public event Action? Started;

    internal TimeSpan RetryDelay { get; set; } = TimeSpan.FromSeconds(1);

    private static bool Pt => CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "pt";

    public PhoneScreenStatus Status
    {
        get
        {
            lock (_gate)
                return new PhoneScreenStatus(_sessionId is not null, _name, _frame?.Seq ?? 0, _frame?.Width ?? 0, _frame?.Height ?? 0);
        }
    }

    public void OnStarted(string sessionId, string phoneName)
    {
        CancellationTokenSource pull;
        lock (_gate)
        {
            _pull?.Cancel();
            _sessionId = sessionId;
            _name = phoneName;
            _frame = null;
            _pull = pull = new CancellationTokenSource();
            SignalLocked();
        }
        notifier.Notify(Pt ? "Seu celular está mostrando a tela" : "Your phone is showing its screen",
            Pt ? $"A tela de {phoneName} aparece na aba Celular da página do PC Link. O PC não controla o celular."
               : $"{phoneName}'s screen shows in the Phone tab of the PC Link page. The PC does not control the phone.");
        Started?.Invoke();
        _ = PullAsync(sessionId, pull.Token);
    }

    public void OnEnded(string sessionId)
    {
        lock (_gate)
        {
            if (_sessionId != sessionId) return;
            _pull?.Cancel();
            _pull = null;
            _sessionId = null;
            _name = null;
            _frame = null;
            SignalLocked();
        }
        notifier.Notify(Pt ? "Tela do celular encerrada" : "Phone screen ended",
            Pt ? "O PC parou de mostrar a tela do celular." : "The PC stopped showing the phone's screen.");
    }

    /// <summary>The person stopped it on the PC Link page.</summary>
    public async Task StopAsync(CancellationToken ct)
    {
        string? sid;
        lock (_gate) sid = _sessionId;
        if (sid is null) return;
        OnEnded(sid);
        try { await source.StopAsync(sid, ct).ConfigureAwait(false); }
        catch (Exception ex) when (ex is BackendException or HttpRequestException or TaskCanceledException)
        {
            // The server ends it by itself once the PC stops fetching.
            log.LogDebug("Could not tell the server the phone screen stopped: {Message}", ex.Message);
        }
    }

    /// <summary>The newest frame newer than <paramref name="after"/>, waiting up to <paramref name="wait"/>; null if none.</summary>
    public async Task<PhoneFrame?> WaitFrameAsync(long after, TimeSpan wait, CancellationToken ct)
    {
        var deadline = DateTime.UtcNow + wait;
        while (true)
        {
            Task changed;
            lock (_gate)
            {
                if (_frame is { } f && f.Seq > after) return f;
                if (_sessionId is null) return null;
                changed = _changed.Task;
            }
            var left = deadline - DateTime.UtcNow;
            if (left <= TimeSpan.Zero) return null;
            await Task.WhenAny(changed, Task.Delay(left, ct)).ConfigureAwait(false);
            ct.ThrowIfCancellationRequested();
        }
    }

    private async Task PullAsync(string sessionId, CancellationToken ct)
    {
        long after = 0;
        int failures = 0;
        while (!ct.IsCancellationRequested)
        {
            try
            {
                var f = await source.NextAsync(sessionId, after, ct).ConfigureAwait(false);
                failures = 0;
                if (f is null) continue;
                lock (_gate)
                {
                    if (_sessionId != sessionId) return;
                    _frame = f;
                    SignalLocked();
                }
                after = f.Seq;
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested)
            {
                return;
            }
            catch (BackendException ex) when (ex.Status is HttpStatusCode.Gone or HttpStatusCode.NotFound)
            {
                OnEnded(sessionId);
                return;
            }
            catch (Exception ex) when (ex is BackendException or HttpRequestException or TaskCanceledException or IOException)
            {
                if (++failures >= MaxFailures)
                {
                    log.LogInformation("The phone screen stopped: {Message}", ex.Message);
                    OnEnded(sessionId);
                    return;
                }
                try { await Task.Delay(RetryDelay, ct).ConfigureAwait(false); }
                catch (OperationCanceledException) { return; }
            }
        }
    }

    private void SignalLocked()
    {
        var old = _changed;
        _changed = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        old.TrySetResult();
    }
}
