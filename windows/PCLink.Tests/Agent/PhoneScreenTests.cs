using System.Collections.Concurrent;
using System.Net;
using System.Text.Json;
using Microsoft.Extensions.Logging.Abstractions;
using PCLink.Agent.Services;

namespace PCLink.Tests.Agent;

/// <summary>0.11.0: the phone's screen on the PC Link page (receiver + the page's phone routes).</summary>
public class PhoneScreenTests
{
    private sealed class FakeSource : IPhoneScreenSource
    {
        public readonly BlockingCollection<Func<PhoneFrame?>> Next = [];
        public readonly ConcurrentQueue<long> Afters = new();
        public readonly List<string> Stopped = [];

        public Task<PhoneFrame?> NextAsync(string sessionId, long after, CancellationToken ct) => Task.Run(() =>
        {
            Afters.Enqueue(after);
            return Next.Take(ct)();
        }, ct);

        public Task StopAsync(string sessionId, CancellationToken ct)
        {
            lock (Stopped) Stopped.Add(sessionId);
            return Task.CompletedTask;
        }
    }

    private static readonly byte[] Jpeg = [0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 0xFF, 0xD9];

    private static (PhoneScreenReceiver Receiver, FakeSource Source, FakeNotifier Notifier) Create()
    {
        var source = new FakeSource();
        var notifier = new FakeNotifier();
        return (new PhoneScreenReceiver(source, notifier, NullLogger<PhoneScreenReceiver>.Instance) { RetryDelay = TimeSpan.FromMilliseconds(10) },
            source, notifier);
    }

    [Fact]
    public async Task Pulls_frames_and_hands_the_newest_to_the_page()
    {
        var (receiver, source, notifier) = Create();
        int started = 0;
        receiver.Started += () => started++;
        Assert.False(receiver.Status.Active);
        Assert.Null(await receiver.WaitFrameAsync(0, TimeSpan.FromMilliseconds(50), CancellationToken.None));

        receiver.OnStarted("s1", "Pixel 9");
        Assert.Equal(1, started);
        Assert.Single(notifier.Notices);
        Assert.True(receiver.Status.Active);
        Assert.Equal("Pixel 9", receiver.Status.PhoneName);

        source.Next.Add(() => new PhoneFrame(1, 720, 1600, Jpeg));
        var f = await receiver.WaitFrameAsync(0, TimeSpan.FromSeconds(5), CancellationToken.None);
        Assert.NotNull(f);
        Assert.Equal(1, f!.Seq);
        Assert.Equal((1L, 720, 1600), (receiver.Status.Seq, receiver.Status.Width, receiver.Status.Height));
        // Nothing newer yet: the page waits, then gets 2; the pull asks the server for frames after 1.
        var waiting = receiver.WaitFrameAsync(1, TimeSpan.FromSeconds(5), CancellationToken.None);
        Assert.False(waiting.IsCompleted);
        source.Next.Add(() => null); // no frame in time: keep polling
        source.Next.Add(() => new PhoneFrame(2, 720, 1600, Jpeg));
        Assert.Equal(2, (await waiting)!.Seq);
        Assert.Contains(1L, source.Afters);

        receiver.OnEnded("other"); // not this session
        Assert.True(receiver.Status.Active);
        receiver.OnEnded("s1");
        Assert.False(receiver.Status.Active);
        Assert.Null(await receiver.WaitFrameAsync(0, TimeSpan.FromMilliseconds(50), CancellationToken.None));
        Assert.Equal(2, notifier.Notices.Count);
    }

    [Fact]
    public async Task Ends_when_the_server_says_the_session_ended()
    {
        var (receiver, source, _) = Create();
        receiver.OnStarted("s1", "Pixel");
        source.Next.Add(() => throw new BackendException(HttpStatusCode.Gone, null, "ended"));
        for (int i = 0; i < 100 && receiver.Status.Active; i++) await Task.Delay(20);
        Assert.False(receiver.Status.Active);
    }

    [Fact]
    public async Task Gives_up_after_repeated_network_errors()
    {
        var (receiver, source, _) = Create();
        receiver.OnStarted("s1", "Pixel");
        for (int i = 0; i < 5; i++) source.Next.Add(() => throw new HttpRequestException("down"));
        for (int i = 0; i < 200 && receiver.Status.Active; i++) await Task.Delay(20);
        Assert.False(receiver.Status.Active);
    }

    [Fact]
    public async Task Page_shows_the_phone_and_can_only_stop_it()
    {
        var (receiver, source, _) = Create();
        var opened = new List<string>();
        var server = new StatusPageServer(new AgentState(), NullLogger<StatusPageServer>.Instance, () => [], "abc123", receiver) { Port = 50123, OpenWindow = opened.Add };
        const string host = "127.0.0.1:50123";
        Assert.Equal(204, (await server.RespondAsync("GET", "/abc123/phone/frame?after=0", host, CancellationToken.None)).Status);

        receiver.OnStarted("s1", "Pixel 9");
        Assert.Single(opened); // the page was not open yet
        source.Next.Add(() => new PhoneFrame(3, 720, 1600, Jpeg));
        var r = await server.RespondAsync("GET", "/abc123/phone/frame?after=0", host, CancellationToken.None);
        Assert.Equal(200, r.Status);
        Assert.Equal("image/jpeg", r.ContentType);
        Assert.Equal(Jpeg, r.Body);
        Assert.Equal("3", r.Headers!["X-Frame-Seq"]);
        Assert.Equal("1600", r.Headers["X-Frame-Height"]);

        using (var json = JsonDocument.Parse(server.Respond("GET", "/abc123/state", host).Body))
        {
            var phone = json.RootElement.GetProperty("phoneScreen");
            Assert.True(phone.GetProperty("active").GetBoolean());
            Assert.Equal("Pixel 9", phone.GetProperty("phoneName").GetString());
            Assert.Equal(720, phone.GetProperty("width").GetInt32());
        }

        // Only phone/stop takes a POST, and only under the token and the loopback host.
        Assert.Equal(405, (await server.RespondAsync("POST", "/abc123/state", host, CancellationToken.None)).Status);
        Assert.Equal(404, (await server.RespondAsync("POST", "/wrong1/phone/stop", host, CancellationToken.None)).Status);
        Assert.Equal(400, (await server.RespondAsync("POST", "/abc123/phone/stop", "evil.example", CancellationToken.None)).Status);
        Assert.True(receiver.Status.Active);
        Assert.Equal(204, (await server.RespondAsync("POST", "/abc123/phone/stop", host, CancellationToken.None)).Status);
        Assert.False(receiver.Status.Active);
        Assert.Equal(["s1"], source.Stopped);
    }
}
