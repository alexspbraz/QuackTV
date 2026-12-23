using QuackTV.Core.Settings;

namespace QuackTV.Tests;

public class EngineOptionsTests
{
    [Fact]
    public void Certificates_are_checked_unless_switched_off()
    {
        Assert.False(new AppSettings().EngineOptions().ContainsKey("tls-verify"));
        Assert.Equal("no", new AppSettings { VerifyCertificates = false }.EngineOptions()["tls-verify"]);
    }

    [Fact]
    public void Decoding_choice_reaches_the_player()
    {
        Assert.Equal("auto-safe", new AppSettings().EngineOptions()["hwdec"]);
        Assert.Equal("no", new AppSettings { Hwdec = "no" }.EngineOptions()["hwdec"]);
        Assert.Equal("nvdec,nvdec-copy", new AppSettings { Hwdec = "nvdec" }.EngineOptions()["hwdec"]);
        Assert.Equal("d3d11va", new AppSettings { Hwdec = "d3d11va" }.EngineOptions()["hwdec"]);
    }
}
