using System.IO;
using System.IO.Pipes;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;

namespace QuackTV.App;

/// <summary>
/// One QuackTV per data folder and Windows session: two would fight over one-stream accounts and overwrite each
/// other's settings. A second launch hands its argument to the first over a pipe only this user can open.
/// </summary>
public sealed class SingleInstance : IDisposable
{
    private const int MaxLength = 32 * 1024;
    private readonly CancellationTokenSource _closing = new();
    private readonly Mutex _mutex;
    private readonly string _name;

    private SingleInstance(Mutex mutex, string name) => (_mutex, _name) = (mutex, name);

    /// <returns>Null if another copy already has this data folder.</returns>
    public static SingleInstance? TryClaim(string dataFolder)
    {
        var hash = SHA256.HashData(Encoding.UTF8.GetBytes(Path.GetFullPath(dataFolder).TrimEnd('\\').ToUpperInvariant()));
        var name = $"QuackTV-{Convert.ToHexString(hash, 0, 8)}-{System.Diagnostics.Process.GetCurrentProcess().SessionId}";
        // Never locked, only kept open: whether it already existed is the answer, and it goes with the process.
        var mutex = new Mutex(false, @"Local\" + name, out var first);
        if (first) return new SingleInstance(mutex, name);
        mutex.Dispose();
        return null;
    }

    /// <summary>Calls <paramref name="received"/>, off the UI thread, with each later launch's argument ("" for none).</summary>
    public void Listen(Action<string> received) => _ = Task.Run(async () =>
    {
        while (!_closing.IsCancellationRequested)
        {
            try
            {
                using var pipe = new NamedPipeServerStream(_name, PipeDirection.In, 1, PipeTransmissionMode.Byte,
                    PipeOptions.Asynchronous | PipeOptions.CurrentUserOnly);
                await pipe.WaitForConnectionAsync(_closing.Token);
                using var limit = CancellationTokenSource.CreateLinkedTokenSource(_closing.Token);
                limit.CancelAfter(TimeSpan.FromSeconds(5));
                var buffer = new byte[MaxLength + 1];
                int length = 0, read;
                while (length < buffer.Length && (read = await pipe.ReadAsync(buffer.AsMemory(length), limit.Token)) > 0) length += read;
                if (length <= MaxLength) received(Encoding.UTF8.GetString(buffer, 0, length));
            }
            catch (Exception ex) when (!_closing.IsCancellationRequested)
            {
                QuackTV.Core.Logging.Log.Warn($"second launch not received: {ex.Message}");
                await Task.Delay(500);
            }
            catch (OperationCanceledException)
            {
                return;
            }
        }
    });

    /// <summary>For the second copy. False if the first one does not answer.</summary>
    public static bool Send(string dataFolder, string argument)
    {
        var hash = SHA256.HashData(Encoding.UTF8.GetBytes(Path.GetFullPath(dataFolder).TrimEnd('\\').ToUpperInvariant()));
        var name = $"QuackTV-{Convert.ToHexString(hash, 0, 8)}-{System.Diagnostics.Process.GetCurrentProcess().SessionId}";
        try
        {
            using var pipe = new NamedPipeClientStream(".", name, PipeDirection.Out, PipeOptions.CurrentUserOnly);
            pipe.Connect(3000);
            AllowSetForegroundWindow(-1); // or the first window could only flash in the taskbar
            pipe.Write(Encoding.UTF8.GetBytes(argument));
            return true;
        }
        catch (Exception ex) when (ex is TimeoutException or IOException or UnauthorizedAccessException)
        {
            return false;
        }
    }

    /// <summary>From here a second launch gets no answer, and so opens its own window once this one is gone.</summary>
    public void StopListening() => _closing.Cancel();

    public void Dispose()
    {
        _closing.Cancel();
        _mutex.Dispose();
    }

    [DllImport("user32.dll")] private static extern bool AllowSetForegroundWindow(int processId);
}
