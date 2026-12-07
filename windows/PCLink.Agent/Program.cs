using PCLink.Agent.Commands;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;
using PCLink.Agent.Services;
using PCLink.Core.Config;
using PCLink.Hardware;

// --background (Windows sign-in): start without opening the PC Link page. Not passed on to the host's configuration.
bool background = args.Contains("--background", StringComparer.OrdinalIgnoreCase);
args = args.Where(a => !a.Equals("--background", StringComparison.OrdinalIgnoreCase)).ToArray();

// Installed per-user bundle: the agent is the launcher (no console window); data lives in %LOCALAPPDATA%\PCLink.
if (Bundle.IsInstalled && Environment.UserInteractive)
{
    if (string.IsNullOrEmpty(Environment.GetEnvironmentVariable("PCLINK_DATA_DIR")))
        Environment.SetEnvironmentVariable("PCLINK_DATA_DIR", Bundle.UserDataDirectory);
    Bundle.PrepareUserData(PcLinkPaths.DataDirectory);
    Environment.CurrentDirectory = PcLinkPaths.DataDirectory;
}
// Started with Windows: no page now, but a phone that starts showing its screen still opens it.
if (background && Environment.GetEnvironmentVariable("PCLINK_OPEN_PAGE") != "0") Environment.SetEnvironmentVariable("PCLINK_OPEN_PAGE", "phone");

// One PC Link per user: opening it again just shows the page of the one already running.
using var single = new Mutex(initiallyOwned: true, @"Local\PCLink.Agent", out bool firstInstance);
if (!firstInstance)
{
    string urlFile = Path.Combine(PcLinkPaths.DataDirectory, StatusPageServer.UrlFileName);
    if (!background && File.Exists(urlFile)) StatusPageWindow.Open(File.ReadAllText(urlFile).Trim());
    return;
}

var builder = Host.CreateApplicationBuilder(args);
builder.Services.AddWindowsService(o => o.ServiceName = PcLinkPaths.ServiceName);
builder.Logging.AddProvider(new FileLoggerProvider(PcLinkPaths.LogDirectory));
// Per-request HTTP client logs only when something goes wrong.
builder.Logging.AddFilter("System.Net.Http", LogLevel.Warning);

builder.Services.AddSingleton<AgentConfigStore>();
builder.Services.AddSingleton<AgentState>();
builder.Services.AddSingleton<DeviceIdentity>();
builder.Services.AddSingleton(sp => new HardwareCollector(new HardwareCollectorOptions
{
    EnableSensors = sp.GetRequiredService<AgentConfigStore>().Current.HardwareSensorsEnabled,
}));
builder.Services.AddHttpClient(nameof(BackendClient), c => c.Timeout = TimeSpan.FromSeconds(20));
builder.Services.AddSingleton(sp => new BackendClient(
    sp.GetRequiredService<IHttpClientFactory>().CreateClient(nameof(BackendClient)),
    sp.GetRequiredService<AgentConfigStore>()));
builder.Services.AddSingleton<DeviceTokenProvider>();
builder.Services.AddSingleton<IPowerActions, WindowsPowerActions>();
builder.Services.AddSingleton<IQuickActions, WindowsQuickActions>();
builder.Services.AddSingleton<UserNotifier>();
builder.Services.AddSingleton<IUserNotifier>(sp => sp.GetRequiredService<UserNotifier>());
builder.Services.AddSingleton<IScreenshotSink, BackendScreenshotSink>();
builder.Services.AddSingleton<IPcClipboard, WindowsClipboard>();
builder.Services.AddSingleton<IPcFiles>(_ => LocalFiles.ForCurrentUser());
builder.Services.AddSingleton<CommandExecutor>();
builder.Services.AddSingleton<ILiveFrameSink, BackendLiveFrameSink>();
builder.Services.AddSingleton<IRemoteInput, WindowsRemoteInput>();
builder.Services.AddSingleton<IFrameSourceFactory, DxgiFrameSourceFactory>();
builder.Services.AddSingleton<IVideoEncoderFactory, MediaFoundationVideoFactory>();
builder.Services.AddSingleton<IAudioSourceFactory, WasapiLoopbackFactory>();
builder.Services.AddSingleton<IAudioEncoderFactory, MediaFoundationAacFactory>();
builder.Services.AddSingleton<LiveViewHost>();
builder.Services.AddSingleton<IPhoneScreenSource, BackendPhoneScreenSource>();
builder.Services.AddSingleton<PhoneScreenReceiver>();
builder.Services.AddSingleton<IPcFacts, WindowsPcFacts>();
// Start order matters (hosted services start one after another): page and tray icon first so something is visible
// right away, then the local server (waits until it answers), then the backend connection.
builder.Services.AddSingleton<StatusPageServer>();
builder.Services.AddHostedService(sp => sp.GetRequiredService<StatusPageServer>());
builder.Services.AddHostedService<TrayIcon>();
builder.Services.AddHostedService<LocalServer>();
builder.Services.AddHostedService<BackendConnection>();

await builder.Build().RunAsync();
