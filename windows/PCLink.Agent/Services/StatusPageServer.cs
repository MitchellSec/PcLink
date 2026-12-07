using System.Diagnostics;
using System.Globalization;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;
using PCLink.Core.Config;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Services;

public sealed record PageResponse(int Status, string ContentType, byte[] Body, IReadOnlyDictionary<string, string>? Headers = null);

public sealed record PageCode(string Code, string Address, bool Tailscale);

public sealed record PagePhone(string Name, string Platform, bool Online, bool Watching, DateTimeOffset LastActiveAt);

public sealed record PageState(
    string State, string Hostname, string Lang, bool Paired, string? Fingerprint,
    DateTimeOffset? ExpiresAt, DateTimeOffset Now, IReadOnlyList<PageCode> Codes, IReadOnlyList<PagePhone>? Phones,
    PhoneScreenStatus? PhoneScreen = null);

/// <summary>
/// The PC Link page: a small local web page with the connection code, styled like the website and the phone app.
/// Loopback only (127.0.0.1, random port) behind a random per-run token in the path, and the Host header must be
/// the loopback address (no DNS rebinding). Read-only: it shows what the window used to print, nothing more.
/// The launcher's console window stays the indicator that PC Link is running.
/// </summary>
public sealed class StatusPageServer : BackgroundService
{
    public const string UrlFileName = "status-page.url";
    // blob: images only: the phone's frames, fetched from this page's own phone/frame path (0.11.0).
    private const string Csp = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' blob:; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";

    private readonly AgentState _state;
    private readonly ILogger<StatusPageServer> _log;
    private readonly Func<IReadOnlyList<LocalAddress>> _addresses;
    private readonly PhoneScreenReceiver? _phone;
    private long _lastStatePoll;

    internal string Token { get; }
    internal int Port { get; set; }
    /// <summary>Opens the page window; tests replace it.</summary>
    internal Action<string> OpenWindow { get; set; } = StatusPageWindow.Open;

    public StatusPageServer(AgentState state, ILogger<StatusPageServer> log, PhoneScreenReceiver? phone = null)
        : this(state, log, ConnectionCodeDisplay.Addresses, Convert.ToHexString(RandomNumberGenerator.GetBytes(24)).ToLowerInvariant(), phone) { }

    internal StatusPageServer(AgentState state, ILogger<StatusPageServer> log, Func<IReadOnlyList<LocalAddress>> addresses, string token,
        PhoneScreenReceiver? phone = null)
    {
        _state = state;
        _log = log;
        _addresses = addresses;
        Token = token;
        _phone = phone;
        if (phone is not null) phone.Started += OnPhoneStarted;
    }

    /// <summary>A phone started showing its screen: open the page unless it is already open (it polls every 2 s).</summary>
    private void OnPhoneStarted()
    {
        if (Port == 0 || !OpensForPhone(Environment.GetEnvironmentVariable("PCLINK_OPEN_PAGE"))) return;
        if (Environment.TickCount64 - Interlocked.Read(ref _lastStatePoll) > 5_000) OpenWindow(Url);
    }

    /// <summary>PCLINK_OPEN_PAGE: "0" never opens the page by itself, "phone" (--background) only when a phone shows its screen.</summary>
    internal static bool OpensAtStart(string? setting) => setting is not ("0" or "phone");
    internal static bool OpensForPhone(string? setting) => setting != "0";

    internal string Url => $"http://127.0.0.1:{Port}/{Token}/";

    protected override async Task ExecuteAsync(CancellationToken ct)
    {
        // As a Windows service there is no desktop to show a page on.
        if (!Environment.UserInteractive) return;
        var listener = new TcpListener(IPAddress.Loopback, 0);
        listener.Start();
        Port = ((IPEndPoint)listener.LocalEndpoint).Port;
        string urlFile = Path.Combine(PcLinkPaths.DataDirectory, UrlFileName);
        try
        {
            File.WriteAllText(urlFile, Url);
            ConnectionCodeDisplay.UsePage(Url);
            if (OpensAtStart(Environment.GetEnvironmentVariable("PCLINK_OPEN_PAGE"))) StatusPageWindow.Open(Url);
            while (!ct.IsCancellationRequested)
            {
                var client = await listener.AcceptTcpClientAsync(ct).ConfigureAwait(false);
                _ = Task.Run(() => ServeAsync(client, ct), ct);
            }
        }
        catch (OperationCanceledException) when (ct.IsCancellationRequested) { }
        finally
        {
            listener.Stop();
            try { File.Delete(urlFile); } catch (IOException) { } catch (UnauthorizedAccessException) { }
        }
    }

    private async Task ServeAsync(TcpClient client, CancellationToken ct)
    {
        using (client)
        using (var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct))
        {
            timeout.CancelAfter(TimeSpan.FromSeconds(5));
            try
            {
                var stream = client.GetStream();
                var buffer = new byte[8192];
                int length = 0;
                while (length < buffer.Length)
                {
                    int n = await stream.ReadAsync(buffer.AsMemory(length), timeout.Token).ConfigureAwait(false);
                    if (n == 0) break;
                    length += n;
                    if (buffer.AsSpan(0, length).IndexOf("\r\n\r\n"u8) >= 0) break;
                }
                var (method, target, host) = ParseRequest(Encoding.ASCII.GetString(buffer, 0, length));
                var response = await RespondAsync(method, target, host, timeout.Token).ConfigureAwait(false);
                await stream.WriteAsync(Serialize(response), timeout.Token).ConfigureAwait(false);
            }
            catch (Exception ex) when (ex is IOException or SocketException or OperationCanceledException)
            {
                _log.LogDebug("PC Link page request dropped: {Message}", ex.Message);
            }
        }
    }

    internal static (string Method, string Target, string? Host) ParseRequest(string head)
    {
        string[] lines = head.Split("\r\n");
        string[] first = lines[0].Split(' ');
        string? host = null;
        foreach (string line in lines.Skip(1))
        {
            int colon = line.IndexOf(':');
            if (colon > 0 && line[..colon].Trim().Equals("Host", StringComparison.OrdinalIgnoreCase)) host = line[(colon + 1)..].Trim();
        }
        return (first.Length > 0 ? first[0] : "", first.Length > 1 ? first[1] : "", host);
    }

    internal PageResponse Respond(string method, string target, string? host) =>
        RespondAsync(method, target, host, CancellationToken.None).GetAwaiter().GetResult();

    internal async Task<PageResponse> RespondAsync(string method, string target, string? host, CancellationToken ct)
    {
        if (host != $"127.0.0.1:{Port}") return Text(400, "Bad host");
        string prefix = "/" + Token + "/";
        string queryString = "";
        int query = target.IndexOf('?');
        if (query >= 0)
        {
            queryString = target[(query + 1)..];
            target = target[..query];
        }
        if (target.Length < prefix.Length || !CryptographicOperations.FixedTimeEquals(
                Encoding.ASCII.GetBytes(target[..prefix.Length]), Encoding.ASCII.GetBytes(prefix)))
            return Text(404, "Not found");
        string path = target[prefix.Length..];
        // The only thing the page can change: stop showing the phone (0.11.0). Everything else is read-only.
        if (method == "POST" && path == "phone/stop")
        {
            if (_phone is not null) await _phone.StopAsync(ct).ConfigureAwait(false);
            return new PageResponse(204, "text/plain; charset=utf-8", []);
        }
        if (method != "GET") return Text(405, "Method not allowed");
        if (path == "phone/frame") return await PhoneFrameAsync(queryString, ct).ConfigureAwait(false);
        if (path == "state") Interlocked.Exchange(ref _lastStatePoll, Environment.TickCount64);
        return path switch
        {
            "" => Asset("index.html", "text/html; charset=utf-8"),
            "page.css" => Asset("page.css", "text/css; charset=utf-8"),
            "page.js" => Asset("page.js", "text/javascript; charset=utf-8"),
            "icon.png" => Asset("icon.png", "image/png"),
            "state" => new PageResponse(200, "application/json; charset=utf-8",
                JsonSerializer.SerializeToUtf8Bytes(BuildState(_state, _addresses(), Environment.MachineName, DateTimeOffset.UtcNow) with
                {
                    PhoneScreen = _phone?.Status,
                }, JsonOptions)),
            _ => Text(404, "Not found"),
        };
    }

    /// <summary>The newest phone frame newer than <c>after</c>, waiting up to 2 s; 204 when none came.</summary>
    private async Task<PageResponse> PhoneFrameAsync(string queryString, CancellationToken ct)
    {
        long after = 0;
        foreach (string part in queryString.Split('&'))
            if (part.StartsWith("after=", StringComparison.Ordinal) && long.TryParse(part[6..], NumberStyles.None, CultureInfo.InvariantCulture, out long n))
                after = n;
        var frame = _phone is null ? null : await _phone.WaitFrameAsync(after, TimeSpan.FromSeconds(2), ct).ConfigureAwait(false);
        if (frame is null) return new PageResponse(204, "text/plain; charset=utf-8", []);
        return new PageResponse(200, "image/jpeg", frame.Jpeg, new Dictionary<string, string>
        {
            ["X-Frame-Seq"] = frame.Seq.ToString(CultureInfo.InvariantCulture),
            ["X-Frame-Width"] = frame.Width.ToString(CultureInfo.InvariantCulture),
            ["X-Frame-Height"] = frame.Height.ToString(CultureInfo.InvariantCulture),
        });
    }

    internal static PageState BuildState(AgentState state, IReadOnlyList<LocalAddress> addresses, string hostname, DateTimeOffset now)
    {
        var code = state.Code;
        bool live = code is not null && code.ExpiresAt > now;
        var codes = live
            ? addresses.Select(a => new PageCode(ConnectionCode.Encode(a.Address, code!.Code), a.Address.ToString(), a.IsTailscale)).ToList()
            : [];
        string lang = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "pt" ? "pt" : "en";
        return new PageState(state.ConnectionState, hostname, lang, code?.Paired ?? false,
            code?.Fingerprint ?? state.Fingerprint, live ? code!.ExpiresAt : null, now, codes,
            state.Phones?.Select(p => new PagePhone(p.DeviceName, p.Platform, p.Online, p.Watching, p.LastActiveAt)).ToList());
    }

    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    private static PageResponse Asset(string name, string contentType)
    {
        using var stream = typeof(StatusPageServer).Assembly.GetManifestResourceStream("StatusPage." + name);
        if (stream is null) return Text(404, "Not found");
        using var copy = new MemoryStream();
        stream.CopyTo(copy);
        return new PageResponse(200, contentType, copy.ToArray());
    }

    private static PageResponse Text(int status, string text) => new(status, "text/plain; charset=utf-8", Encoding.UTF8.GetBytes(text));

    private static byte[] Serialize(PageResponse r)
    {
        string reason = r.Status switch { 200 => "OK", 204 => "No Content", 400 => "Bad Request", 404 => "Not Found", 405 => "Method Not Allowed", _ => "Error" };
        string head = $"HTTP/1.1 {r.Status} {reason}\r\nContent-Type: {r.ContentType}\r\nContent-Length: {r.Body.Length}\r\n" +
                      $"Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\n" +
                      $"Content-Security-Policy: {Csp}\r\nConnection: close\r\n" +
                      string.Concat((r.Headers ?? new Dictionary<string, string>()).Select(h => $"{h.Key}: {h.Value}\r\n")) + "\r\n";
        return [.. Encoding.ASCII.GetBytes(head), .. r.Body];
    }
}

/// <summary>Opens the PC Link page in its own app-style window (Edge --app), or the default browser as a fallback.</summary>
public static class StatusPageWindow
{
    /// <summary>
    /// Own browser profile, so the window keeps its size. 1.0.1: a separate profile is not enough to keep extensions
    /// away from the page: Edge signs it in with the Windows account and syncs them in (MetaMask opened its own tab).
    /// </summary>
    internal static string[] EdgeArguments(string url, string profile) =>
        ["--app=" + url, "--window-size=560,860", "--user-data-dir=" + profile, "--no-first-run", "--disable-extensions", "--disable-sync"];

    public static void Open(string url)
    {
        string? edge = new[]
        {
            Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86),
            Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
        }.Select(root => Path.Combine(root, "Microsoft", "Edge", "Application", "msedge.exe")).FirstOrDefault(File.Exists);
        try
        {
            if (edge is not null)
            {
                string profile = Path.Combine(PcLinkPaths.DataDirectory, "page-profile");
                var psi = new ProcessStartInfo(edge) { UseShellExecute = false };
                foreach (string a in EdgeArguments(url, profile)) psi.ArgumentList.Add(a);
                Process.Start(psi);
            }
            else
            {
                Process.Start(new ProcessStartInfo(url) { UseShellExecute = true });
            }
        }
        catch (Exception ex) when (ex is System.ComponentModel.Win32Exception or InvalidOperationException)
        {
            Console.WriteLine("PC Link: " + url);
        }
    }
}
