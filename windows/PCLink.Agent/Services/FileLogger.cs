using Microsoft.Extensions.Logging;

namespace PCLink.Agent.Services;

/// <summary>Daily rolling file log in %ProgramData%\PCLink\logs (7 files kept). Callers must never log secrets.</summary>
public sealed class FileLoggerProvider(string directory) : ILoggerProvider
{
    private readonly Lock _lock = new();

    public ILogger CreateLogger(string categoryName) => new FileLogger(this, categoryName);

    internal void Write(string line)
    {
        lock (_lock)
        {
            try
            {
                Directory.CreateDirectory(directory);
                string file = Path.Combine(directory, $"agent-{DateTime.UtcNow:yyyyMMdd}.log");
                File.AppendAllText(file, line + Environment.NewLine);
                foreach (var old in Directory.GetFiles(directory, "agent-*.log").OrderByDescending(f => f).Skip(7)) File.Delete(old);
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }

    public void Dispose() { }

    private sealed class FileLogger(FileLoggerProvider owner, string category) : ILogger
    {
        public IDisposable? BeginScope<TState>(TState state) where TState : notnull => null;
        public bool IsEnabled(LogLevel logLevel) => logLevel >= LogLevel.Information;
        public void Log<TState>(LogLevel logLevel, EventId eventId, TState state, Exception? exception, Func<TState, Exception?, string> formatter)
        {
            if (!IsEnabled(logLevel)) return;
            string cat = category[(category.LastIndexOf('.') + 1)..];
            owner.Write($"{DateTime.UtcNow:O} {logLevel,-11} {cat}: {formatter(state, exception)}{(exception is null ? "" : " | " + exception.GetType().Name + ": " + exception.Message)}");
        }
    }
}
