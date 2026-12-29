using System.IO;
using System.Windows;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using QRCoder;
using QuackTV.Core.Localization;
using QuackTV.Core.Net;

namespace QuackTV.App.Views;

/// <summary>A code for the phone to scan. Listens only while this is open, and for five minutes at most.</summary>
public partial class PhoneDialog : Window
{
    private PhonePairing? _server;
    private readonly DispatcherTimer _expiry = new() { Interval = TimeSpan.FromMinutes(5) };

    public PhoneDialog()
    {
        InitializeComponent();
        TextScale.Apply(this);
        _expiry.Tick += (_, _) => Expire();
        Loaded += (_, _) => { Start(); _expiry.Start(); };
        Closed += (_, _) => { Stop(); _expiry.Stop(); };
    }

    public Paired? Result { get; private set; }

    private void Start()
    {
        if (PhonePairing.LocalAddress() is not { } host)
        {
            Message.Text = L.T("Connect this device to your home network first.");
            Code.Visibility = Address.Visibility = Notes.Visibility = Visibility.Collapsed;
            return;
        }
        _server = new PhonePairing(got => Dispatcher.BeginInvoke(() =>
        {
            if (!IsVisible) return;
            Result = got;
            DialogResult = true;
        }), () => Dispatcher.BeginInvoke(Expire));
        var address = $"http://{host}:{_server.Port}/{_server.Code}";
        using var data = QRCodeGenerator.GenerateQrCode(address, QRCodeGenerator.ECCLevel.M);
        var image = new BitmapImage();
        image.BeginInit();
        image.CacheOption = BitmapCacheOption.OnLoad;
        image.StreamSource = new MemoryStream(new PngByteQRCode(data).GetGraphic(8));
        image.EndInit();
        Code.Source = image;
        Address.Text = address;
        Message.Text = L.T("Scan with your phone, on the same home network.");
        Notes.Text = L.T("The login crosses your home network unencrypted.") + " " + L.T("If Windows asks, allow QuackTV on private networks.") + " " +
            L.T("If the page does not open on the phone, open Windows Security, \"Allow an app through firewall\", and tick QuackTV for your network."); // after "Cancel", Windows does not ask again
    }

    private void Expire()
    {
        Stop();
        _expiry.Stop();
        Message.Text = L.T("The code has expired. Close this and try again.");
        Code.Visibility = Address.Visibility = Notes.Visibility = Visibility.Collapsed;
    }

    private void Stop()
    {
        _server?.Dispose();
        _server = null;
    }
}
