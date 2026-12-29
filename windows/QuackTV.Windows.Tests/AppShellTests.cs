using System.Xml.Linq;
using QuackTV.App;

namespace QuackTV.Tests;

public class AppShellTests
{
    [Fact]
    public async Task A_second_launch_hands_its_argument_to_the_first()
    {
        var folder = Path.Combine(Path.GetTempPath(), $"quacktv-one-{Guid.NewGuid():N}");
        using var first = SingleInstance.TryClaim(folder);
        Assert.NotNull(first);
        Assert.Null(SingleInstance.TryClaim(folder.ToUpperInvariant() + "\\"));
        var received = System.Threading.Channels.Channel.CreateUnbounded<string>();
        first.Listen(argument => received.Writer.TryWrite(argument));
        using var limit = new CancellationTokenSource(TimeSpan.FromSeconds(20));
        foreach (var argument in new[] { @"C:\Vídeos\a film.mp4", "" })
        {
            Assert.True(SingleInstance.Send(folder, argument));
            Assert.Equal(argument, await received.Reader.ReadAsync(limit.Token));
        }
    }

    [Fact]
    public void Every_theme_has_the_same_colours()
    {
        var root = new DirectoryInfo(AppContext.BaseDirectory);
        while (!File.Exists(Path.Combine(root.FullName, "QuackTV.slnx"))) root = root.Parent!;
        var keys = new[] { "Dark", "Light", "HighContrast" }.Select(theme =>
            XDocument.Load(Path.Combine(root.FullName, "windows", "QuackTV.App", "Themes", theme + ".xaml")).Root!.Elements()
                .Select(e => (string)e.Attribute(XName.Get("Key", "http://schemas.microsoft.com/winfx/2006/xaml"))!).Order().ToList()).ToList();
        Assert.Equal(keys[0], keys[1]);
        Assert.Equal(keys[0], keys[2]);
    }

    [Theory]
    [InlineData(null, 1.0)]
    [InlineData(100, 1.0)]
    [InlineData(125, 1.25)]
    [InlineData(225, 1.5)]
    public void The_windows_text_size_is_followed_within_limits(int? percent, double factor) => Assert.Equal(factor, TextScale.Clamp(percent));
}
