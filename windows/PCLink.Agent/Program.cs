using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;
using PCLink.Agent.Services;
using PCLink.Core.Config;
using PCLink.Hardware;

var builder = Host.CreateApplicationBuilder(args);
builder.Services.AddWindowsService(o => o.ServiceName = PcLinkPaths.ServiceName);
builder.Logging.AddProvider(new FileLoggerProvider(PcLinkPaths.LogDirectory));
// Keep the visible window readable: per-request HTTP client logs only when something goes wrong.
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
builder.Services.AddHostedService<BackendConnection>();
builder.Services.AddHostedService<StatusPageServer>();

await builder.Build().RunAsync();
