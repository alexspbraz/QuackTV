using QuackTV.Core.Epg;

namespace QuackTV.Tests;

public class VersionSwitchTests
{
    [Theory]
    [InlineData("TVI", "TVI SD")]
    [InlineData("TVI HD", "TVI 4K")]
    [InlineData("Sports 1 HD", "Sports 1 [backup] SD")]
    [InlineData("PT: TVI FHD", "PT| TVI")]
    public void QualityDoesNotMakeAnotherChannel(string a, string b) =>
        Assert.Equal(ChannelMatcher.Version(a).Key, ChannelMatcher.Version(b).Key);

    [Theory]
    [InlineData("Sports 1", "Sports 2")]
    [InlineData("TVI", "TVI 24")]
    [InlineData("TVI", "TVI +1")]
    [InlineData("PT: Sports 1", "UK: Sports 1")]
    [InlineData("Sports 1 (UK)", "Sports 1 (PT)")]
    [InlineData("[UK] Sports 1", "[PT] Sports 1")]
    [InlineData("TVI", "TVI (+1)")]
    public void DifferentChannelsStayApart(string a, string b) =>
        Assert.NotEqual(ChannelMatcher.Version(a).Key, ChannelMatcher.Version(b).Key);

    [Fact]
    public void BracketedQualityStillRanks() => Assert.Equal(3, ChannelMatcher.Version("TVI [4K]").Rank);

    [Fact]
    public void HdIsTriedFirstAnd4kLast() =>
        Assert.Equal(["TVI HD", "TVI", "TVI SD", "TVI 4K"],
            new[] { "TVI 4K", "TVI SD", "TVI", "TVI HD" }.OrderBy(n => ChannelMatcher.Version(n).Rank));
}
