namespace PCLink.Agent.Services;

/// <summary>Device access token via challenge/sign/token. Refreshes 2 minutes before expiry. Never logged.</summary>
public sealed class DeviceTokenProvider(BackendClient backend, DeviceIdentity identity, AgentConfigStore config)
{
    private static readonly TimeSpan RefreshMargin = TimeSpan.FromMinutes(2);
    private readonly SemaphoreSlim _gate = new(1, 1);
    private string? _token;
    private DateTimeOffset _expiresAt;

    public DateTimeOffset ExpiresAt => _expiresAt;

    public async Task<string> GetTokenAsync(CancellationToken ct, bool forceRefresh = false)
    {
        await _gate.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            if (!forceRefresh && _token is not null && DateTimeOffset.UtcNow < _expiresAt - RefreshMargin) return _token;
            string deviceId = config.Current.DeviceId ?? throw new InvalidOperationException("Device is not paired.");
            var ch = await backend.ChallengeAsync(deviceId, ct).ConfigureAwait(false);
            var tok = await backend.TokenAsync(new(deviceId, ch.Challenge, identity.Sign(deviceId, ch.Challenge)), ct).ConfigureAwait(false);
            _token = tok.AccessToken;
            _expiresAt = tok.ExpiresAt;
            return _token;
        }
        finally { _gate.Release(); }
    }

    public void Invalidate() { _token = null; _expiresAt = default; }
}
