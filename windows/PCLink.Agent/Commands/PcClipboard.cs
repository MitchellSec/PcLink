using System.Runtime.InteropServices;

namespace PCLink.Agent.Commands;

/// <summary>This PC's clipboard: text (PROTOCOL.md: Clipboard, 0.9.4) and pictures (0.10.1).</summary>
public interface IPcClipboard
{
    /// <summary>The clipboard's text, or null when it holds none.</summary>
    string? GetText();
    void SetText(string text);

    /// <summary>Puts the picture in <paramref name="path"/> on the clipboard; NOT_AN_IMAGE when it is not one.</summary>
    void SetImage(string path);

    /// <summary>Saves the clipboard's picture as PNG at <paramref name="path"/>; false when it holds none.</summary>
    bool SaveImagePng(string path);
}

/// <summary>The Windows clipboard, used from a short-lived STA thread as it requires; retried while another app holds it.</summary>
public sealed class WindowsClipboard : IPcClipboard
{
    public string? GetText() => OnSta(() => System.Windows.Forms.Clipboard.ContainsText()
        ? System.Windows.Forms.Clipboard.GetText(System.Windows.Forms.TextDataFormat.UnicodeText)
        : null);

    public void SetText(string text) => OnSta<object?>(() => { System.Windows.Forms.Clipboard.SetText(text, System.Windows.Forms.TextDataFormat.UnicodeText); return null; });

    /// <summary>Largest picture taken from or put on the clipboard, each side (PROTOCOL.md, 0.10.1).</summary>
    public const int MaxImageSide = 7680;
    /// <summary>Largest picture file put on the clipboard.</summary>
    public const long MaxImageBytes = 20L * 1024 * 1024;

    public void SetImage(string path)
    {
        if (new FileInfo(path).Length > MaxImageBytes) throw new CommandFailedException("NOT_AN_IMAGE", "The picture is larger than 20 MiB.");
        System.Drawing.Image image;
        try
        {
            // Copied into memory so the file is not kept open.
            using var source = System.Drawing.Image.FromStream(new MemoryStream(File.ReadAllBytes(path)));
            if (source.Width > MaxImageSide || source.Height > MaxImageSide)
                throw new CommandFailedException("NOT_AN_IMAGE", "The picture is too large.");
            image = new System.Drawing.Bitmap(source);
        }
        catch (ArgumentException) { throw new CommandFailedException("NOT_AN_IMAGE", "The file is not a picture."); }
        using (image) OnSta<object?>(() => { System.Windows.Forms.Clipboard.SetImage(image); return null; });
    }

    public bool SaveImagePng(string path) => OnSta(() =>
    {
        if (!System.Windows.Forms.Clipboard.ContainsImage()) return false;
        using var image = System.Windows.Forms.Clipboard.GetImage();
        if (image is null) return false;
        if (image.Width > MaxImageSide || image.Height > MaxImageSide)
            throw new CommandFailedException("NOT_AN_IMAGE", "The copied picture is too large.");
        image.Save(path, System.Drawing.Imaging.ImageFormat.Png);
        return true;
    });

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
