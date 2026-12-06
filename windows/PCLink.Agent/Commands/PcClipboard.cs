using System.Runtime.InteropServices;

namespace PCLink.Agent.Commands;

/// <summary>This PC's clipboard, text only (PROTOCOL.md: Clipboard, 0.9.4).</summary>
public interface IPcClipboard
{
    /// <summary>The clipboard's text, or null when it holds none.</summary>
    string? GetText();
    void SetText(string text);
}

/// <summary>The Windows clipboard, used from a short-lived STA thread as it requires; retried while another app holds it.</summary>
public sealed class WindowsClipboard : IPcClipboard
{
    public string? GetText() => OnSta(() => System.Windows.Forms.Clipboard.ContainsText()
        ? System.Windows.Forms.Clipboard.GetText(System.Windows.Forms.TextDataFormat.UnicodeText)
        : null);

    public void SetText(string text) => OnSta<object?>(() => { System.Windows.Forms.Clipboard.SetText(text, System.Windows.Forms.TextDataFormat.UnicodeText); return null; });

    private static T OnSta<T>(Func<T> work)
    {
        T result = default!;
        Exception? error = null;
        var t = new Thread(() =>
        {
            for (int attempt = 0; ; attempt++)
            {
                try { result = work(); error = null; return; }
                catch (ExternalException ex) when (attempt < 5) { error = ex; Thread.Sleep(50); }
                catch (Exception ex) { error = ex; return; }
            }
        });
        t.SetApartmentState(ApartmentState.STA);
        t.Start();
        t.Join();
        return error switch
        {
            null => result,
            ExternalException => throw new CommandFailedException("CLIPBOARD_UNAVAILABLE", "Another app is using the clipboard."),
            _ => throw error,
        };
    }
}
