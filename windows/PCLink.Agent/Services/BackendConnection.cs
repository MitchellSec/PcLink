using System.Net;
using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;
using PCLink.Core.Ipc;
using PCLink.Core.Protocol;
using PCLink.Hardware;

namespace PCLink.Agent.Services;

/// <summary>
/// Agent lifecycle against the backend: pairing (when there is no device id), device authentication,
/// the WebSocket connection with reconnect/backoff, and live telemetry at the adaptive cadence.
/// Commands go to <see cref="CommandExecutor"/>; session signaling comes in a later stage; unknown message types are ignored.
/// </summary>
public sealed class BackendConnection(
    AgentConfigStore config,
    AgentState state,
    BackendClient backend,
    DeviceIdentity identity,
    DeviceTokenProvider tokens,
    HardwareCollector hardware,
    CommandExecutor commands,
    ILogger<BackendConnection> log,
    LiveViewHost? live = null,
    IPcFacts? facts = null,
    PhoneScreenReceiver? phone = null) : BackgroundService
{
    /// <summary>Sends an envelope while the WebSocket is open (null otherwise). Settable so tests can capture output.</summary>
    internal Func<WsEnvelope, Task>? Sender { get; set; }

    private const string RemoteWatcher = "remote";
    private static readonly TimeSpan PairingPoll = TimeSpan.FromSeconds(3);
    /** Link codes live 10 minutes on the server; a fresh one is shown a little before that. */
    private static readonly TimeSpan LinkCodeRefresh = TimeSpan.FromMinutes(9);
    private readonly SemaphoreSlim _linkCodeUsed = new(0, 1);

    private readonly AdaptiveInterval _interval = new(
        TimeSpan.FromSeconds(Math.Max(1, config.Current.TelemetryActiveIntervalSeconds)),
        TimeSpan.FromSeconds(Math.Max(10, config.Current.TelemetryIdleIntervalSeconds)));

    internal AdaptiveInterval Interval => _interval;
    internal const string RemoteWatcherName = RemoteWatcher;

    protected override async Task ExecuteAsync(CancellationToken ct)
    {
        int attempt = 0;
        while (!ct.IsCancellationRequested)
        {
            try
            {
                if (config.Current.DeviceId is null)
                {
                    await PairAsync(ct).ConfigureAwait(false);
                    attempt = 0;
                    continue;
                }
                bool opened = await RunConnectionAsync(ct).ConfigureAwait(false);
                if (opened) attempt = 0;
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested) { break; }
            catch (BackendException ex) when (ex.Status == HttpStatusCode.Unauthorized && config.Current.DeviceId is not null)
            {
                // The backend no longer accepts this credential (device removed while we were offline).
                log.LogWarning("Device credential rejected by the backend; returning to pairing.");
                ResetToUnpaired();
                continue;
            }
            catch (Exception ex)
            {
                state.ConnectionState = ConnectionStates.Error;
                state.SetError(ex.Message);
                log.LogWarning("Backend connection failed: {Message}", ex.Message);
            }
            state.ConnectionState = config.Current.DeviceId is null ? ConnectionStates.NotPaired : ConnectionStates.Disconnected;
            await Task.Delay(Backoff(attempt++), ct).ConfigureAwait(false);
        }
    }

    /// <summary>1 s, 2 s, 4 s … capped at 60 s, with ±20 % jitter.</summary>
    internal static TimeSpan Backoff(int attempt)
    {
        double baseSeconds = Math.Min(60, Math.Pow(2, Math.Min(attempt, 6)));
        double jitter = 0.8 + Random.Shared.NextDouble() * 0.4;
        return TimeSpan.FromSeconds(baseSeconds * jitter);
    }

    private async Task PairAsync(CancellationToken ct)
    {
        state.ConnectionState = ConnectionStates.Pairing;
        var info = hardware.GetDeviceInfo(BackendClient.AgentVersion);
        var code = await backend.CreatePairingCodeAsync(new PairingCodeRequest(identity.PublicKeySpkiBase64, info), ct).ConfigureAwait(false);
        state.Fingerprint = code.Fingerprint;
        state.Pairing = new PairingInfoDto(code.Code, code.Fingerprint,
            $"pclink://pair?code={Uri.EscapeDataString(code.Code)}&fp={Uri.EscapeDataString(code.Fingerprint)}", code.ExpiresAt);
        // The Desktop app reads the code over IPC. The log line helps headless setups; the log folder is
        // admin-only and the code is useless without a logged-in owner confirming it within 5 minutes.
        log.LogInformation("Pairing code {Code} (fingerprint {Fingerprint}) valid until {Expires:u}", code.Code, code.Fingerprint, code.ExpiresAt);
        state.Code = new CurrentCode(code.Code, code.ExpiresAt, code.Fingerprint, Paired: false);
        ConnectionCodeDisplay.Show(code.Code, code.ExpiresAt, code.Fingerprint, ConnectionCodeDisplay.Addresses());
        try
        {
            while (!ct.IsCancellationRequested)
            {
                await Task.Delay(PairingPoll, ct).ConfigureAwait(false);
                var st = await backend.GetPairingStatusAsync(code.PairingId, code.PollSecret, ct).ConfigureAwait(false);
                switch (st.Status)
                {
                    case PairingStatus.Confirmed when st.DeviceId is not null:
                        config.Update(c => c.DeviceId = st.DeviceId);
                        tokens.Invalidate();
                        log.LogInformation("Paired as device {DeviceId}", st.DeviceId);
                        return;
                    case PairingStatus.Expired:
                    case PairingStatus.Locked:
                        log.LogInformation("Pairing code {Status}; issuing a new one", st.Status);
                        return;
                }
            }
        }
        finally { state.Pairing = null; }
    }

    /// <returns>true when the socket opened (resets backoff).</returns>
    private async Task<bool> RunConnectionAsync(CancellationToken ct)
    {
        state.ConnectionState = ConnectionStates.Connecting;
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        var ticket = await backend.WsTicketAsync(token, ct).ConfigureAwait(false);
        using var ws = new ClientWebSocket();
        ws.Options.KeepAliveInterval = TimeSpan.FromSeconds(20);
        ws.Options.SetRequestHeader("X-Client", "windows/" + BackendClient.AgentVersion);
        await ws.ConnectAsync(backend.WebSocketUri(ticket.Ticket), ct).ConfigureAwait(false);
        state.ConnectionState = ConnectionStates.Connected;
        state.SetError(null);
        log.LogInformation("Connected to backend");

        using var linked = CancellationTokenSource.CreateLinkedTokenSource(ct);
        var sendLock = new SemaphoreSlim(1, 1);
        Sender = async env =>
        {
            byte[] bytes = PcLinkJson.SerializeToUtf8(env);
            await sendLock.WaitAsync(linked.Token).ConfigureAwait(false);
            try { await ws.SendAsync(bytes, WebSocketMessageType.Text, true, linked.Token).ConfigureAwait(false); }
            finally { sendLock.Release(); }
        };
        _sentState = null;
        config.Changed += SendStateIfChanged;
        await SendStateAsync().ConfigureAwait(false);
        Task telemetry = TelemetryLoopAsync(ws, sendLock, linked.Token);
        Task linkCodes = LinkCodeLoopAsync(linked.Token);
        Task phones = OwnerSessionsLoopAsync(linked.Token);
        Task factsLoop = FactsLoopAsync(linked.Token);
        try
        {
            await ReceiveLoopAsync(ws, linked.Token).ConfigureAwait(false);
        }
        finally
        {
            config.Changed -= SendStateIfChanged;
            live?.OnDisconnected();
            _interval.RemoveWatcher(RemoteWatcher);
            Sender = null;
            await linked.CancelAsync().ConfigureAwait(false);
            try { await telemetry.ConfigureAwait(false); } catch (OperationCanceledException) { }
            try { await linkCodes.ConfigureAwait(false); } catch (OperationCanceledException) { }
            try { await phones.ConfigureAwait(false); } catch (OperationCanceledException) { }
            try { await factsLoop.ConfigureAwait(false); } catch (OperationCanceledException) { }
        }
        return true;
    }

    /// <summary>Keeps the list of the owner's signed-in phones fresh for the PC Link page (every 5 s while connected).</summary>
    private async Task OwnerSessionsLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
                state.Phones = (await backend.GetOwnerSessionsAsync(token, ct).ConfigureAwait(false)).Sessions;
            }
            catch (BackendException ex) when (ex.Status is HttpStatusCode.Forbidden or HttpStatusCode.NotFound)
            {
                return; // older server without this endpoint
            }
            catch (Exception ex) when (ex is not OperationCanceledException)
            {
                log.LogDebug("Could not list the owner's phones: {Message}", ex.Message);
            }
            await Task.Delay(TimeSpan.FromSeconds(5), ct).ConfigureAwait(false);
        }
    }

    private async Task ReceiveLoopAsync(ClientWebSocket ws, CancellationToken ct)
    {
        var buffer = new byte[8 * 1024];
        using var message = new MemoryStream();
        while (ws.State == WebSocketState.Open && !ct.IsCancellationRequested)
        {
            var r = await ws.ReceiveAsync(buffer, ct).ConfigureAwait(false);
            if (r.MessageType == WebSocketMessageType.Close) return;
            message.Write(buffer, 0, r.Count);
            if (message.Length > WsEnvelope.MaxMessageBytes)
            {
                await ws.CloseAsync(WebSocketCloseStatus.MessageTooBig, null, ct).ConfigureAwait(false);
                return;
            }
            if (!r.EndOfMessage) continue;
            WsEnvelope? env = null;
            try { env = PcLinkJson.Deserialize<WsEnvelope>(message.ToArray()); }
            catch (JsonException) { log.LogDebug("Ignoring malformed message"); }
            message.SetLength(0);
            if (env is not null) Handle(env);
        }
    }

    /// <summary>Handles one inbound message. A malformed payload is logged and dropped, never allowed to tear down the socket.</summary>
    internal void Handle(WsEnvelope env)
    {
        try { HandleCore(env); }
        catch (JsonException) { log.LogDebug("Ignoring {Type} with a malformed payload", env.Type); }
    }

    private void HandleCore(WsEnvelope env)
    {
        switch (env.Type)
        {
            case WsTypes.TelemetrySubscribe:
                _interval.SetWatcher(RemoteWatcher);
                break;
            case WsTypes.TelemetryUnsubscribe:
                _interval.RemoveWatcher(RemoteWatcher);
                break;
            case WsTypes.DevicePermissions:
                if (env.PayloadAs<DevicePermissionsPayload>() is { } perms)
                    config.Update(c =>
                    {
                        c.Permissions.RemoveAll(p => p.UserId == perms.UserId);
                        c.Permissions.Add(perms);
                    });
                break;
            case WsTypes.CommandExecute:
                if (env.PayloadAs<CommandDto>() is { } cmd) _ = RunCommandAsync(cmd);
                break;
            case WsTypes.SessionRequest:
                if (env.PayloadAs<SessionRequestPayload>() is { } req && live is not null && Sender is { } send)
                    _ = live.OnRequestAsync(req, config.Current.DeviceId, send);
                break;
            case WsTypes.SessionInput:
                if (env.PayloadAs<SessionInputPayload>() is { } input) live?.OnInput(input);
                break;
            case WsTypes.SessionQuality:
                if (env.PayloadAs<SessionQualityPayload>() is { } quality) live?.OnQuality(quality);
                break;
            case WsTypes.SessionEnded:
                if (env.PayloadAs<SessionEndPayload>() is { } ended) live?.OnEnded(ended.SessionId);
                break;
            case WsTypes.PhoneScreenStarted:
                if (env.PayloadAs<PhoneScreenStartedPayload>() is { } shown) phone?.OnStarted(shown.SessionId, shown.PhoneName);
                break;
            case WsTypes.PhoneScreenEnded:
                if (env.PayloadAs<SessionEndPayload>() is { } hidden) phone?.OnEnded(hidden.SessionId);
                break;
            case WsTypes.DeviceLinkCodeUsed:
                // A phone just connected with the code on screen: show a new one right away.
                if (_linkCodeUsed.CurrentCount == 0) _linkCodeUsed.Release();
                break;
            case WsTypes.DeviceRevoked:
                log.LogWarning("This PC was removed from its owner's account; returning to pairing.");
                ResetToUnpaired();
                break;
            case WsTypes.Error:
                if (env.PayloadAs<ErrorPayload>() is { } err) log.LogDebug("Backend error {Code}: {Message}", err.Code, err.Message);
                break;
        }
    }

    /// <summary>Runs a command off the receive loop and reports each step back as <c>command.update</c>.</summary>
    private string? _sentState;
    private readonly SemaphoreSlim _stateLock = new(1, 1);
    private bool? _locked;
    private IReadOnlyList<string>? _addresses;
    private TailscaleState? _tailscale;

    /// <summary>
    /// Tells the server whether remote access is paused, whether the PC is locked, its LAN addresses and Tailscale
    /// (after every connect and on each change; PROTOCOL.md device.state).
    /// </summary>
    internal async Task SendStateAsync()
    {
        await _stateLock.WaitAsync().ConfigureAwait(false);
        try
        {
            var payload = new DeviceStatePayload(config.Current.RemoteAccessPaused, _locked, _addresses, _tailscale);
            string json = System.Text.Json.JsonSerializer.Serialize(payload, PcLinkJson.Options);
            if (Sender is not { } send || _sentState == json) return;
            _sentState = json;
            try { await send(WsEnvelope.Create(WsTypes.DeviceState, payload, config.Current.DeviceId)).ConfigureAwait(false); }
            catch (Exception ex) when (ex is not OutOfMemoryException)
            {
                _sentState = null; // resent after the next connect
                log.LogDebug("Could not send the PC state: {Message}", ex.Message);
            }
        }
        finally { _stateLock.Release(); }
    }

    /// <summary>Lock screen every 2 s; addresses and Tailscale every 30 s (0.9.9). Sends only what changed.</summary>
    private async Task FactsLoopAsync(CancellationToken ct)
    {
        if (facts is null) return;
        var slow = TimeSpan.FromSeconds(30);
        DateTime nextSlow = DateTime.MinValue;
        while (!ct.IsCancellationRequested)
        {
            try
            {
                _locked = facts.Locked();
                if (DateTime.UtcNow >= nextSlow)
                {
                    nextSlow = DateTime.UtcNow + slow;
                    _addresses = facts.LanAddresses();
                    _tailscale = await facts.TailscaleAsync(ct).ConfigureAwait(false);
                }
                await SendStateAsync().ConfigureAwait(false);
            }
            catch (Exception ex) when (ex is not OperationCanceledException and not OutOfMemoryException)
            {
                log.LogDebug("Could not read the PC state: {Message}", ex.Message);
            }
            await Task.Delay(TimeSpan.FromSeconds(2), ct).ConfigureAwait(false);
        }
    }

    private void SendStateIfChanged() => _ = SendStateAsync();

    internal async Task RunCommandAsync(CommandDto cmd)
    {
        try
        {
            await commands.ExecuteAsync(cmd, async update =>
            {
                if (Sender is { } send)
                    await send(WsEnvelope.Create(WsTypes.CommandUpdate, update, config.Current.DeviceId)).ConfigureAwait(false);
            }).ConfigureAwait(false);
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            log.LogWarning("Command {Id} could not be completed: {Message}", cmd.Id, ex.Message);
        }
    }

    /// <summary>
    /// While paired and connected, keeps a link code on screen so another phone (or this one after a reinstall) can
    /// connect with just the code. Servers that are not personal answer 403: then no code is shown.
    /// </summary>
    private async Task LinkCodeLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
                var link = await backend.CreateLinkCodeAsync(token, ct).ConfigureAwait(false);
                state.Code = new CurrentCode(link.Code, link.ExpiresAt, identity.Fingerprint, Paired: true);
                ConnectionCodeDisplay.Show(link.Code, link.ExpiresAt, identity.Fingerprint, ConnectionCodeDisplay.Addresses());
            }
            catch (BackendException ex) when (ex.Status is HttpStatusCode.Forbidden or HttpStatusCode.NotFound)
            {
                log.LogDebug("The backend does not offer link codes ({Status}).", ex.Status);
                return;
            }
            catch (Exception ex) when (ex is not OperationCanceledException)
            {
                log.LogDebug("Could not get a link code: {Message}", ex.Message);
            }
            using var wait = CancellationTokenSource.CreateLinkedTokenSource(ct);
            wait.CancelAfter(LinkCodeRefresh);
            try { await _linkCodeUsed.WaitAsync(wait.Token).ConfigureAwait(false); }
            catch (OperationCanceledException) when (!ct.IsCancellationRequested) { /* refresh period elapsed */ }
        }
    }

    private async Task TelemetryLoopAsync(ClientWebSocket ws, SemaphoreSlim sendLock, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && ws.State == WebSocketState.Open)
        {
            var sample = hardware.Collect(config.Current.DeviceId);
            state.LatestSample = sample;
            state.SensorsAvailable = hardware.SensorsAvailable;
            // Live samples only matter to watchers; when nobody watches, the idle tick keeps lastSeen fresh.
            var env = WsEnvelope.Create(WsTypes.TelemetrySample, sample, config.Current.DeviceId);
            byte[] bytes = PcLinkJson.SerializeToUtf8(env);
            if (bytes.Length <= WsEnvelope.MaxMessageBytes)
            {
                await sendLock.WaitAsync(ct).ConfigureAwait(false);
                try { await ws.SendAsync(bytes, WebSocketMessageType.Text, true, ct).ConfigureAwait(false); }
                finally { sendLock.Release(); }
            }
            await _interval.WaitAsync(ct).ConfigureAwait(false);
        }
    }

    private void ResetToUnpaired()
    {
        tokens.Invalidate();
        identity.Reset();
        config.Update(c => { c.DeviceId = null; c.Permissions.Clear(); });
        state.ConnectionState = ConnectionStates.NotPaired;
        state.Code = null;
        state.Phones = null;
    }
}
