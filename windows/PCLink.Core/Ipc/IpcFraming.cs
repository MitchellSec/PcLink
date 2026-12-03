using System.Buffers.Binary;

namespace PCLink.Core.Ipc;

/// <summary>
/// Named-pipe framing: 4-byte little-endian length followed by a UTF-8 JSON body. Bodies are limited to 1 MiB.
/// </summary>
public static class IpcFraming
{
    public const int MaxFrameBytes = 1024 * 1024;

    public static async Task WriteFrameAsync(Stream stream, ReadOnlyMemory<byte> body, CancellationToken ct = default)
    {
        if (body.Length > MaxFrameBytes) throw new IpcFrameException($"Frame of {body.Length} bytes exceeds the {MaxFrameBytes} byte limit.");
        var buffer = new byte[4 + body.Length];
        BinaryPrimitives.WriteInt32LittleEndian(buffer, body.Length);
        body.CopyTo(buffer.AsMemory(4));
        await stream.WriteAsync(buffer, ct).ConfigureAwait(false);
        await stream.FlushAsync(ct).ConfigureAwait(false);
    }

    /// <summary>Reads one frame. Returns null on a clean end-of-stream at a frame boundary.</summary>
    /// <exception cref="IpcFrameException">Truncated frame, negative or oversized length.</exception>
    public static async Task<byte[]?> ReadFrameAsync(Stream stream, CancellationToken ct = default)
    {
        var header = new byte[4];
        int got = await ReadAtLeastAsync(stream, header, ct).ConfigureAwait(false);
        if (got == 0) return null;
        if (got < 4) throw new IpcFrameException("Stream ended inside a frame header.");
        int length = BinaryPrimitives.ReadInt32LittleEndian(header);
        if (length < 0 || length > MaxFrameBytes) throw new IpcFrameException($"Invalid frame length {length}.");
        var body = new byte[length];
        if (length > 0 && await ReadAtLeastAsync(stream, body, ct).ConfigureAwait(false) < length)
            throw new IpcFrameException("Stream ended inside a frame body.");
        return body;
    }

    private static async Task<int> ReadAtLeastAsync(Stream stream, byte[] buffer, CancellationToken ct)
    {
        int total = 0;
        while (total < buffer.Length)
        {
            int n = await stream.ReadAsync(buffer.AsMemory(total), ct).ConfigureAwait(false);
            if (n == 0) break;
            total += n;
        }
        return total;
    }
}

public sealed class IpcFrameException(string message) : IOException(message);
