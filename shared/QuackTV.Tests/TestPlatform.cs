using System.Runtime.CompilerServices;
using QuackTV.Core.ViewModels;

namespace QuackTV.Tests;

/// <summary>No interface thread: timers never fire, as in a test that pumps no messages, unless it asks for them.</summary>
internal sealed class TestPlatform : UiPlatform
{
    [ModuleInitializer]
    public static void Use() => Current = new TestPlatform();

    /// <summary>Set while a model is made on this thread: its timers run, and all its late work takes turns.</summary>
    [ThreadStatic] public static object? Turns;

    public override IUiTimer Timer(TimeSpan interval) => Turns is { } turns ? new Running(turns) { Interval = interval } : new Still { Interval = interval };
    public override Action<Action> Poster() => Turns is { } turns ? action => { lock (turns) action(); } : action => action();
    public override Task<string?> PickFileAsync(string title, params FileKind[] kinds) => Task.FromResult<string?>(null);

    private sealed class Still : IUiTimer
    {
        public TimeSpan Interval { get; set; }
        public bool IsEnabled { get; private set; }
        public event Action Tick { add { } remove { } }
        public void Start() => IsEnabled = true;
        public void Stop() => IsEnabled = false;
    }

    private sealed class Running : IUiTimer
    {
        private readonly System.Timers.Timer _timer = new();

        public Running(object turns) => _timer.Elapsed += (_, _) =>
        {
            lock (turns) if (IsEnabled) Tick?.Invoke();
        };

        public TimeSpan Interval { get => TimeSpan.FromMilliseconds(_timer.Interval); set => _timer.Interval = Math.Max(1, value.TotalMilliseconds); }
        public bool IsEnabled => _timer.Enabled;
        public event Action? Tick;
        public void Start() => _timer.Start();
        public void Stop() => _timer.Stop();
    }
}
