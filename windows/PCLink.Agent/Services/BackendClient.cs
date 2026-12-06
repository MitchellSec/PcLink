using System.Net;
using System.Net.Http.Json;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Services;

public sealed class BackendException(HttpStatusCode status, string? code, string message) : Exception(message)
{
    public HttpStatusCode Status { get; } = status;
    public string? Code { get; } = code;
}

/// <summary>REST client for the device-side endpoints of PROTOCOL.md.</summary>
public sealed class BackendClient(HttpClient http, AgentConfigStore config)
{
    public const string AgentVersion = "0.1.0";

    public Uri ApiBase
    {
        get
        {
            var b = ValidateBackendUrl(config.Current);
            return new Uri(b.ToString().TrimEnd('/') + "/api/v1/");
        }
    }

    /// <summary>Plain HTTP is only accepted for loopback (development); everything else must be HTTPS.</summary>
    public static Uri ValidateBackendUrl(PCLink.Core.Config.AgentConfig cfg)
    {
        if (!Uri.TryCreate(cfg.BackendUrl, UriKind.Absolute, out var u) || (u.Scheme != Uri.UriSchemeHttps && u.Scheme != Uri.UriSchemeHttp))
            throw new InvalidOperationException("backendUrl in agent.json is not a valid http(s) URL.");
        if (u.Scheme == Uri.UriSchemeHttp && !u.IsLoopback)
            throw new InvalidOperationException("backendUrl must use HTTPS (plain HTTP is only allowed for localhost).");
        return u;
    }

    public Uri WebSocketUri(string ticket)
    {
        var b = ValidateBackendUrl(config.Current);
        var ub = new UriBuilder(b) { Scheme = b.Scheme == Uri.UriSchemeHttps ? "wss" : "ws" };
        ub.Path = ub.Path.TrimEnd('/') + "/ws";
        ub.Query = "ticket=" + Uri.EscapeDataString(ticket);
        return ub.Uri;
    }

    public Task<PairingCodeResponse> CreatePairingCodeAsync(PairingCodeRequest req, CancellationToken ct) =>
        SendAsync<PairingCodeResponse>(HttpMethod.Post, "pairing/codes", req, null, null, ct);

    public Task<PairingStatusResponse> GetPairingStatusAsync(string pairingId, string pollSecret, CancellationToken ct) =>
        SendAsync<PairingStatusResponse>(HttpMethod.Get, $"pairing/codes/{Uri.EscapeDataString(pairingId)}/status", null, null,
            ("X-Pairing-Secret", pollSecret), ct);

    public Task<DeviceChallengeResponse> ChallengeAsync(string deviceId, CancellationToken ct) =>
        SendAsync<DeviceChallengeResponse>(HttpMethod.Post, "devices/auth/challenge", new DeviceChallengeRequest(deviceId), null, null, ct);

    public Task<DeviceTokenResponse> TokenAsync(DeviceTokenRequest req, CancellationToken ct) =>
        SendAsync<DeviceTokenResponse>(HttpMethod.Post, "devices/auth/token", req, null, null, ct);

    public Task<LinkCodeResponse> CreateLinkCodeAsync(string deviceToken, CancellationToken ct) =>
        SendAsync<LinkCodeResponse>(HttpMethod.Post, "agent/link-code", null, deviceToken, null, ct);

    public Task<OwnerSessionsResponse> GetOwnerSessionsAsync(string deviceToken, CancellationToken ct) =>
        SendAsync<OwnerSessionsResponse>(HttpMethod.Get, "agent/owner-sessions", null, deviceToken, null, ct);

    /// <summary>Uploads a SCREENSHOT command's JPEG (PROTOCOL.md: Screenshot image path).</summary>
    public async Task UploadScreenshotAsync(string deviceToken, string commandId, byte[] jpeg, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Put, new Uri(ApiBase, $"agent/commands/{Uri.EscapeDataString(commandId)}/screenshot"));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        req.Headers.Authorization = new("Bearer", deviceToken);
        req.Content = new ByteArrayContent(jpeg);
        req.Content.Headers.ContentType = new("image/jpeg");
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode) throw new BackendException(resp.StatusCode, null, $"Screenshot upload failed ({(int)resp.StatusCode}).");
    }

    /// <summary>Clipboard text for a CLIPBOARD_GET command (0.9.4): held in memory by the server, taken once by the phone.</summary>
    public async Task UploadClipboardAsync(string deviceToken, string commandId, string text, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Put, new Uri(ApiBase, $"agent/commands/{Uri.EscapeDataString(commandId)}/clipboard"));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        req.Headers.Authorization = new("Bearer", deviceToken);
        req.Content = new StringContent(text, System.Text.Encoding.UTF8, "text/plain");
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode) throw new BackendException(resp.StatusCode, null, $"Clipboard upload failed ({(int)resp.StatusCode}).");
    }

    /// <summary>A FILE_READ chunk (0.9.5): held in memory by the server, taken once by the phone.</summary>
    public async Task UploadFileChunkAsync(string deviceToken, string commandId, byte[] data, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Put, new Uri(ApiBase, $"agent/commands/{Uri.EscapeDataString(commandId)}/file"));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        req.Headers.Authorization = new("Bearer", deviceToken);
        req.Content = new ByteArrayContent(data);
        req.Content.Headers.ContentType = new("application/octet-stream");
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode) throw new BackendException(resp.StatusCode, null, $"File upload failed ({(int)resp.StatusCode}).");
    }

    /// <summary>The chunk of a FILE_WRITE command (0.9.5), as the phone sent it.</summary>
    public async Task<byte[]> DownloadFileChunkAsync(string deviceToken, string commandId, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Get, new Uri(ApiBase, $"agent/commands/{Uri.EscapeDataString(commandId)}/file"));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        req.Headers.Authorization = new("Bearer", deviceToken);
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode) throw new BackendException(resp.StatusCode, null, $"File download failed ({(int)resp.StatusCode}).");
        return await resp.Content.ReadAsByteArrayAsync(ct).ConfigureAwait(false);
    }

    /// <summary>Uploads one live-view frame; the server answers once the phone took it (PROTOCOL.md: Live screen view).</summary>
    public async Task UploadFrameAsync(string deviceToken, string sessionId, byte[] jpeg, int width, int height, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Put,
            new Uri(ApiBase, $"agent/sessions/{Uri.EscapeDataString(sessionId)}/frame?width={width}&height={height}"));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        req.Headers.Authorization = new("Bearer", deviceToken);
        req.Content = new ByteArrayContent(jpeg);
        req.Content.Headers.ContentType = new("image/jpeg");
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode) throw new BackendException(resp.StatusCode, null, $"Frame upload failed ({(int)resp.StatusCode}).");
    }

    /// <summary>The next frame of the phone's screen (0.11.0) newer than <paramref name="after"/>; null when none came in time.</summary>
    public async Task<PhoneFrame?> NextPhoneFrameAsync(string deviceToken, string sessionId, long after, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Get,
            new Uri(ApiBase, $"agent/phone-screen/{Uri.EscapeDataString(sessionId)}/frame?after={after}"));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        req.Headers.Authorization = new("Bearer", deviceToken);
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (resp.StatusCode == HttpStatusCode.NoContent) return null;
        if (!resp.IsSuccessStatusCode) throw new BackendException(resp.StatusCode, null, $"Phone frame failed ({(int)resp.StatusCode}).");
        static long Header(HttpResponseMessage r, string name) =>
            r.Headers.TryGetValues(name, out var v) && long.TryParse(v.FirstOrDefault(), out long n) ? n : 0;
        byte[] jpeg = await resp.Content.ReadAsByteArrayAsync(ct).ConfigureAwait(false);
        return new PhoneFrame(Header(resp, "X-Frame-Seq"), (int)Header(resp, "X-Frame-Width"), (int)Header(resp, "X-Frame-Height"), jpeg);
    }

    /// <summary>The person stopped the phone's screen on the PC (0.11.0).</summary>
    public async Task StopPhoneScreenAsync(string deviceToken, string sessionId, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Delete, new Uri(ApiBase, $"agent/phone-screen/{Uri.EscapeDataString(sessionId)}"));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        req.Headers.Authorization = new("Bearer", deviceToken);
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode && resp.StatusCode is not (HttpStatusCode.NotFound or HttpStatusCode.Gone))
            throw new BackendException(resp.StatusCode, null, $"Phone screen stop failed ({(int)resp.StatusCode}).");
    }

    /// <summary>One H.264 access unit of a live screen session (0.9.0); returns once the server takes it (back-pressure).</summary>
    public async Task UploadVideoAsync(string deviceToken, string sessionId, byte[] unit, bool key, int width, int height, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Put, new Uri(ApiBase,
            $"agent/sessions/{Uri.EscapeDataString(sessionId)}/video?key={(key ? "true" : "false")}&width={width}&height={height}"));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        req.Headers.Authorization = new("Bearer", deviceToken);
        req.Content = new ByteArrayContent(unit);
        req.Content.Headers.ContentType = new("application/octet-stream");
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode) throw new BackendException(resp.StatusCode, null, $"Video upload failed ({(int)resp.StatusCode}).");
    }

    public async Task UploadAudioAsync(string deviceToken, string sessionId, byte[] pcm, int rate, int channels, CancellationToken ct,
        string codec = "PCM16")
    {
        using var req = new HttpRequestMessage(HttpMethod.Put, new Uri(ApiBase,
            $"agent/sessions/{Uri.EscapeDataString(sessionId)}/audio?rate={rate}&channels={channels}" + (codec == "PCM16" ? "" : $"&codec={codec}")));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        req.Headers.Authorization = new("Bearer", deviceToken);
        req.Content = new ByteArrayContent(pcm);
        req.Content.Headers.ContentType = new("application/octet-stream");
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode) throw new BackendException(resp.StatusCode, null, $"Audio upload failed ({(int)resp.StatusCode}).");
    }

    public Task<WsTicketResponse> WsTicketAsync(
string deviceToken, CancellationToken ct) =>
        SendAsync<WsTicketResponse>(HttpMethod.Post, "ws/ticket", null, deviceToken, null, ct);

    private async Task<T> SendAsync<T>(HttpMethod method, string path, object? body, string? bearer, (string, string)? header, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(method, new Uri(ApiBase, path));
        req.Headers.TryAddWithoutValidation("X-Client", "windows/" + AgentVersion);
        if (bearer is not null) req.Headers.Authorization = new("Bearer", bearer);
        if (header is { } h) req.Headers.TryAddWithoutValidation(h.Item1, h.Item2);
        if (body is not null) req.Content = JsonContent.Create(body, body.GetType(), options: PcLinkJson.Options);
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode)
        {
            ProblemDetailsDto? pd = null;
            try { pd = await resp.Content.ReadFromJsonAsync<ProblemDetailsDto>(PcLinkJson.Options, ct).ConfigureAwait(false); }
            catch (Exception) { /* non-JSON error body */ }
            throw new BackendException(resp.StatusCode, pd?.Code, $"{method} /api/v1/{path.Split('/')[0]}… failed: {(int)resp.StatusCode} {pd?.Code} {pd?.Detail ?? pd?.Title}".Trim());
        }
        return await resp.Content.ReadFromJsonAsync<T>(PcLinkJson.Options, ct).ConfigureAwait(false)
               ?? throw new BackendException(resp.StatusCode, null, "Empty response body.");
    }
}
