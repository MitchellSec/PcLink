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
public sealed class TrayIcon(IHostApplicationLifetime lifetime, StatusPageServer page, AgentState state, UserNotifier notifier,
    AgentConfigStore config, LiveViewHost live)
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
        // While the phone views the screen (0.6.0): always visible here, one click stops it.
        var stopView = new ToolStripMenuItem(pt ? "Parar de mostrar a tela ao celular" : "Stop showing the screen to the phone")
        {
            Visible = live.Active,
        };
        stopView.Click += (_, _) => live.StopFromPc();
        // Pause remote access: the phone can still see the monitor, but no command runs until resumed (0.5.0).
        var pause = new ToolStripMenuItem(pt ? "Pausar acesso remoto" : "Pause remote access")
        {
            CheckOnClick = false,
            Checked = config.Current.RemoteAccessPaused,
        };
        pause.Click += (_, _) =>
        {
            bool paused = !config.Current.RemoteAccessPaused;
            config.Update(c => c.RemoteAccessPaused = paused);
            notifier.Notify(PauseNotice(paused, pt).Title, PauseNotice(paused, pt).Text);
        };
        menu.Opening += (_, _) =>
        {
            pause.Checked = config.Current.RemoteAccessPaused;
            stopView.Visible = live.Active;
        };
        menu.Items.Add(pause);
        menu.Items.Add(stopView);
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
        void OnLiveChanged()
        {
            try { menu.BeginInvoke(() => { stopView.Visible = live.Active; icon.Text = Tooltip(pt); }); }
            catch (InvalidOperationException) { }
        }
        live.Changed += OnLiveChanged;
        icon.Text = Tooltip(pt);

        _context = new ApplicationContext();
        Application.Run(_context);
        live.Changed -= OnLiveChanged;
        notifier.Attach(null);
        icon.Visible = false;
        menu.Dispose();
    }

    internal static (string Title, string Text) PauseNotice(bool paused, bool pt) => paused
        ? (pt ? "Acesso remoto pausado" : "Remote access paused",
           pt ? "O celular ainda vê o monitoramento, mas nenhum comando será executado até você retomar." : "The phone can still see monitoring, but no command will run until you resume.")
        : (pt ? "Acesso remoto retomado" : "Remote access resumed",
           pt ? "O celular voltou a poder enviar comandos permitidos." : "The phone can send allowed commands again.");

    private string Tooltip(bool pt)
    {
        int online = state.Phones?.Count(p => p.Online) ?? 0;
        if (live.Active)
            return pt ? "PC Link · o celular está vendo a tela" : "PC Link · your phone is viewing the screen";
        if (config.Current.RemoteAccessPaused)
            return pt ? "PC Link · acesso remoto pausado" : "PC Link · remote access paused";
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
