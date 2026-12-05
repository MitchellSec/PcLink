using System.Diagnostics;
using System.Security.Cryptography;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;
using PCLink.Core.Config;

namespace PCLink.Agent.Services;

/// <summary>
/// The installed bundle (…\PC Link\Agent\PCLink.Agent.exe next to ..\runtime and ..\backend): the agent is also the
/// launcher, so nothing opens a console window.
/// </summary>
public static class Bundle
{
    public const int ServerPort = 18080;
    public static string AppDirectory => Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, ".."));
    public static string Java => Path.Combine(AppDirectory, "runtime", "bin", "java.exe");
    public static string Jar => Path.Combine(AppDirectory, "backend", "pclink-backend.jar");
    public static bool IsInstalled => File.Exists(Java) && File.Exists(Jar);
    public static string UserDataDirectory =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "PCLink");

    /// <summary>First-run files of the per-user install: data folders and the agent config pointing at the local server.</summary>
    public static void PrepareUserData(string data)
    {
        Directory.CreateDirectory(Path.Combine(data, "backend"));
        Directory.CreateDirectory(Path.Combine(data, "logs"));
        string config = Path.Combine(data, "agent.json");
        if (!File.Exists(config)) File.WriteAllText(config, $"{{ \"backendUrl\": \"http://localhost:{ServerPort}\" }}");
    }
}

/// <summary>
/// Starts this PC's personal PC Link server (the bundled Java runtime + backend jar) with no window, and stops it when
/// the agent stops ("Parar o PC Link" in the tray). Does nothing outside the installed bundle, or when a server already
/// answers on the port.
/// </summary>
public sealed class LocalServer(AgentState state, ILogger<LocalServer> log) : IHostedService
{
    private Process? _java;

    public async Task StartAsync(CancellationToken ct)
    {
        if (!Bundle.IsInstalled || !Environment.UserInteractive) return;
        using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(2) };
        if (await HealthyAsync(http, ct).ConfigureAwait(false)) return;

        string data = PcLinkPaths.DataDirectory;
        var psi = new ProcessStartInfo(Bundle.Java)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            WorkingDirectory = Path.Combine(data, "backend"),
            RedirectStandardOutput = true,
            RedirectStandardError = true,
        };
        // Phones stay signed in until the user taps "Sair": the refresh token renews on every use and lasts a year
        // unused (the PC may be off for long stretches).
        foreach (string a in new[] { "-Xmx256m", "-jar", Bundle.Jar, "--spring.profiles.active=dev", $"--server.port={Bundle.ServerPort}",
                     "--pclink.jwt.refresh-token-ttl=365d" })
            psi.ArgumentList.Add(a);
        // Per-install secret, the same across restarts: phones stay signed in while the PC is off.
        psi.Environment["PCLINK_JWT_SECRET"] = ReadOrCreateSecret(Path.Combine(data, "backend", "jwt.secret"));
        psi.Environment["PCLINK_REGISTRATION"] = "first-user-only";

        _java = Process.Start(psi) ?? throw new InvalidOperationException("Could not start the PC Link server.");
        Pipe(_java.StandardOutput, Path.Combine(data, "logs", "backend.log"));
        Pipe(_java.StandardError, Path.Combine(data, "logs", "backend.err.log"));
        log.LogInformation("Starting the PC Link server (pid {Pid})", _java.Id);

        var until = DateTime.UtcNow.AddMinutes(2);
        while (DateTime.UtcNow < until && !_java.HasExited && !ct.IsCancellationRequested)
        {
            if (await HealthyAsync(http, ct).ConfigureAwait(false)) { log.LogInformation("PC Link server ready"); return; }
            await Task.Delay(1000, ct).ConfigureAwait(false);
        }
        state.ConnectionState = ConnectionStates.Error;
        state.SetError("The PC Link server did not start; see logs\\backend.err.log");
        log.LogError("The PC Link server did not start (see {Log})", Path.Combine(data, "logs", "backend.err.log"));
    }

    public Task StopAsync(CancellationToken ct)
    {
        try
        {
            if (_java is { HasExited: false }) _java.Kill(entireProcessTree: true);
        }
        catch (InvalidOperationException) { }
        catch (System.ComponentModel.Win32Exception ex) { log.LogWarning("Could not stop the PC Link server: {Message}", ex.Message); }
        return Task.CompletedTask;
    }

    private static async Task<bool> HealthyAsync(HttpClient http, CancellationToken ct)
    {
        try
        {
            using var res = await http.GetAsync($"http://localhost:{Bundle.ServerPort}/actuator/health", ct).ConfigureAwait(false);
            return res.IsSuccessStatusCode;
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException) { return false; }
    }

    internal static string ReadOrCreateSecret(string file)
    {
        if (File.Exists(file)) return File.ReadAllText(file).Trim();
        string secret = Convert.ToBase64String(RandomNumberGenerator.GetBytes(48));
        File.WriteAllText(file, secret);
        return secret;
    }

    private static void Pipe(StreamReader from, string file)
    {
        _ = Task.Run(async () =>
        {
            try
            {
                await using var to = new StreamWriter(new FileStream(file, FileMode.Create, FileAccess.Write, FileShare.ReadWrite)) { AutoFlush = true };
                while (await from.ReadLineAsync().ConfigureAwait(false) is { } line) await to.WriteLineAsync(line).ConfigureAwait(false);
            }
            catch (IOException) { }
        });
    }
}
