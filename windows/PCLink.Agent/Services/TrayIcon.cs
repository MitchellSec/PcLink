using System.Drawing;
using System.Globalization;
using System.Windows.Forms;
using Microsoft.Extensions.Hosting;

namespace PCLink.Agent.Services;

/// <summary>
/// The visible indicator while PC Link runs in the background: an icon in the notification area (next to the clock).
/// Click → the PC Link page; right-click → open / stop. The tooltip says how many phones are online.
/// Not shown when running as a Windows service (no desktop).
/// </summary>
public sealed class TrayIcon(IHostApplicationLifetime lifetime, StatusPageServer page, AgentState state, UserNotifier notifier)
    : IHostedService
{
    private Thread? _thread;
    private ApplicationContext? _context;
    private Control? _invoker;

    public Task StartAsync(CancellationToken cancellationToken)
    {
        if (!Environment.UserInteractive) return Task.CompletedTask;
        _thread = new Thread(Run) { IsBackground = true, Name = "PC Link tray" };
        _thread.SetApartmentState(ApartmentState.STA);
        _thread.Start();
        return Task.CompletedTask;
    }

    public Task StopAsync(CancellationToken cancellationToken)
    {
        var invoker = _invoker;
        if (invoker is { IsHandleCreated: true })
        {
            try { invoker.BeginInvoke(() => _context?.ExitThread()); } catch (InvalidOperationException) { }
        }
        _thread?.Join(TimeSpan.FromSeconds(2));
        return Task.CompletedTask;
    }

    private void Run()
    {
        bool pt = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "pt";
        var menu = new ContextMenuStrip();
        menu.Items.Add(pt ? "Abrir o PC Link" : "Open PC Link", null, (_, _) => OpenPage());
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(pt ? "Parar o PC Link" : "Stop PC Link", null, (_, _) => lifetime.StopApplication());
        _invoker = menu;
        _ = menu.Handle; // create the handle on this thread so StopAsync can marshal to it

        using var icon = new NotifyIcon
        {
            Icon = LoadIcon(),
            Text = "PC Link",
            ContextMenuStrip = menu,
            Visible = true,
        };
        icon.MouseClick += (_, e) => { if (e.Button == MouseButtons.Left) OpenPage(); };
        // Notices for the person at the PC (e.g. a screenshot was taken), shown as Windows notifications.
        notifier.Attach((title, text) =>
        {
            try { menu.BeginInvoke(() => icon.ShowBalloonTip(5000, title, text, ToolTipIcon.Info)); }
            catch (InvalidOperationException) { }
        });

        using var timer = new System.Windows.Forms.Timer { Interval = 5000 };
        timer.Tick += (_, _) => icon.Text = Tooltip(pt);
        timer.Start();
        icon.Text = Tooltip(pt);

        _context = new ApplicationContext();
        Application.Run(_context);
        notifier.Attach(null);
        icon.Visible = false;
        menu.Dispose();
    }

    private string Tooltip(bool pt)
    {
        int online = state.Phones?.Count(p => p.Online) ?? 0;
        string text = state.ConnectionState == ConnectionStates.Connected
            ? (pt ? $"PC Link · ativo · {online} celular(es) online" : $"PC Link · on · {online} phone(s) online")
            : (pt ? "PC Link · ativo" : "PC Link · on");
        return text.Length > 63 ? text[..63] : text;
    }

    private void OpenPage()
    {
        if (page.Port > 0) StatusPageWindow.Open(page.Url);
    }

    private static Icon LoadIcon()
    {
        try
        {
            if (Environment.ProcessPath is { } exe && Icon.ExtractAssociatedIcon(exe) is { } own) return own;
        }
        catch (ArgumentException) { }
        return SystemIcons.Application;
    }
}
