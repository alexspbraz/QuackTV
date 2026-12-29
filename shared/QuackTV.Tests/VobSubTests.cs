using QuackTV.Core.Playlists;

namespace QuackTV.Tests;

public class VobSubTests
{
    // Only a real video container may have the protocol limit lifted for its .sub; a list disguised as one may not.
    [Theory]
    [InlineData(new byte[] { 0x1A, 0x45, 0xDF, 0xA3, 0, 0, 0, 0, 0 }, true, true)]
    [InlineData(new byte[] { 0, 0, 0, 24, (byte)'f', (byte)'t', (byte)'y', (byte)'p', 0 }, true, true)]
    [InlineData(new byte[] { 0x1A, 0x45, 0xDF, 0xA3, 0, 0, 0, 0, 0 }, false, false)]
    [InlineData(new byte[] { (byte)'#', (byte)'E', (byte)'X', (byte)'T', (byte)'M', (byte)'3', (byte)'U', (byte)'\n' }, true, false)]
    [InlineData(new byte[] { 0x1A, 0x45, 0xDF, 0xA3, 0, 0, 0, 0, 0 }, true, true, "Film.en.idx")]
    [InlineData(new byte[] { 0x1A, 0x45, 0xDF, 0xA3, 0, 0, 0, 0, 0 }, true, false, "Film 2.idx")]
    public void Only_a_video_with_an_idx_beside_it(byte[] start, bool idx, bool expected, string subtitle = "Film.idx")
    {
        var dir = Directory.CreateTempSubdirectory("quacktv-sub-").FullName;
        try
        {
            var film = Path.Combine(dir, "Film.mkv");
            File.WriteAllBytes(film, start);
            if (idx) File.WriteAllText(Path.Combine(dir, subtitle), "");
            Assert.Equal(expected, LocalReferences.HasVobSub(film));
        }
        finally { TestFolder.Delete(dir); }
    }
}
