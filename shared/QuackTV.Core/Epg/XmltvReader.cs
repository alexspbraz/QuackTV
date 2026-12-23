using QuackTV.Core.Localization;
using SharpCompress.Compressors.Xz;
using System.Globalization;
using System.IO.Compression;
using System.Xml;
using System.Xml.Linq;

namespace QuackTV.Core.Epg;

public sealed record EpgChannel(string Id, IReadOnlyList<string> Names, string? Icon);

/// <summary>Times are UTC Unix seconds. Stop is 0 when the file gives none.</summary>
public sealed record Programme(string Channel, long Start, long Stop, string Title, string? SubTitle, string? Description, string? Category, string? Episode);

/// <summary>Streams an XMLTV file (plain, gzip or xz) one element at a time. The file is untrusted.</summary>
public static class XmltvReader
{
    private const long DefaultMaxBytes = 2L * 1024 * 1024 * 1024;
    private const long MaxElementBytes = 16L * 1024 * 1024; // each one is held in memory whole
    private const int MaxText = 8 * 1024;
    private const int MaxNames = 8, MaxName = 500;
    // Every guide channel is in memory at once while they are matched. A small compressed file can hold any number.
    public const int MaxChannels = 100_000;
    private const int MaxChannelText = 8 * 1024 * 1024;
    private static readonly long Latest = new DateTimeOffset(2101, 1, 1, 0, 0, 0, TimeSpan.Zero).ToUnixTimeSeconds();

    /// <returns><see cref="EpgChannel"/> and <see cref="Programme"/> items in file order; channels past the limits are left out.</returns>
    public static IEnumerable<object> Read(Stream input, long maxBytes = DefaultMaxBytes, int maxChannels = MaxChannels, int maxChannelText = MaxChannelText)
    {
        var ids = new HashSet<string>(StringComparer.Ordinal);
        var room = maxChannelText;
        var settings = new XmlReaderSettings
        {
            // Real files declare a DTD, so it is skipped rather than refused; with no resolver nothing is fetched.
            DtdProcessing = DtdProcessing.Ignore,
            XmlResolver = null,
            IgnoreComments = true,
            IgnoreWhitespace = true,
        };
        var limited = new LimitedStream(Decompress(input), maxBytes);
        using var xml = XmlReader.Create(limited, settings);
        xml.MoveToContent();
        if (xml.NodeType != XmlNodeType.Element || xml.LocalName != "tv")
            throw new InvalidDataException(L.T("This is not an XMLTV guide."));
        xml.Read();

        while (!xml.EOF)
        {
            limited.NextElement();
            if (xml.NodeType == XmlNodeType.Element && xml.LocalName is "channel" or "programme")
            {
                var element = (XElement)XNode.ReadFrom(xml); // moves past the element
                object? item = element.Name.LocalName == "channel" ? Channel(element) : ProgrammeFrom(element);
                if (item is EpgChannel c ? Fits(c.Id, c.Names.Sum(n => n.Length)) : item is Programme p && Fits(p.Channel, 0)) yield return item;
            }
            else xml.Read();
        }

        // Whether there is room for a channel, whichever kind of item names it first.
        bool Fits(string id, int more)
        {
            var known = ids.Contains(id);
            var size = more + (known ? 0 : id.Length);
            if (size > room || (!known && ids.Count >= maxChannels)) return false;
            room -= size;
            ids.Add(id);
            return true;
        }
    }

    private static EpgChannel? Channel(XElement e)
    {
        var id = (string?)e.Attribute("id");
        if (string.IsNullOrWhiteSpace(id) || id.Length > MaxText) return null;
        var names = e.Elements("display-name").Select(n => Cut(n.Value.Trim(), MaxName)).Where(n => n.Length > 0).Take(MaxNames).ToArray();
        return new EpgChannel(id, names, (string?)e.Element("icon")?.Attribute("src") is { Length: <= MaxText } icon ? icon : null);
    }

    private static Programme? ProgrammeFrom(XElement e)
    {
        var channel = (string?)e.Attribute("channel");
        var title = Text(e, "title");
        if (string.IsNullOrWhiteSpace(channel) || channel.Length > MaxText || title is null || !TryParseTime((string?)e.Attribute("start"), out var start))
            return null;
        if (!TryParseTime((string?)e.Attribute("stop"), out var stop) || stop <= start) stop = 0;
        return new Programme(channel, start, stop, title, Text(e, "sub-title"), Text(e, "desc"), Text(e, "category"), Episode(e));
    }

    private static string? Episode(XElement e)
    {
        var numbers = e.Elements("episode-num").ToList();
        var written = numbers.FirstOrDefault(n => (string?)n.Attribute("system") == "onscreen")?.Value.Trim();
        if (!string.IsNullOrEmpty(written)) return Cut(written);

        var parts = numbers.FirstOrDefault(n => (string?)n.Attribute("system") == "xmltv_ns")?.Value.Split('.');
        if (parts is null) return null;
        var text = string.Join(' ', new[] { Number(0, "S"), Number(1, "E") }.Where(p => p is not null));
        return text.Length > 0 ? text : null;

        string? Number(int index, string prefix) =>
            index < parts.Length && int.TryParse(parts[index].Split('/')[0].Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out var n) && n < 100_000
                ? $"{prefix}{n + 1}" : null;
    }

    private static string? Text(XElement e, string name)
    {
        var value = e.Element(name)?.Value.Trim();
        return string.IsNullOrEmpty(value) ? null : Cut(value);
    }

    private static string Cut(string text, int max = MaxText) =>
        text.Length <= max ? text : text[..(char.IsHighSurrogate(text[max - 1]) ? max - 1 : max)];

    /// <summary>"20261128203000 +0100". Seconds and offset are optional; no offset means UTC. Only 1970 to 2100 is believed.</summary>
    public static bool TryParseTime(string? text, out long unixSeconds)
    {
        unixSeconds = 0;
        if (string.IsNullOrWhiteSpace(text)) return false;
        text = text.Trim();
        var digits = 0;
        while (digits < text.Length && digits < 14 && char.IsAsciiDigit(text[digits])) digits++;
        if (digits < 12 || digits % 2 != 0) return false;
        if (!DateTime.TryParseExact(text[..digits].PadRight(14, '0'), "yyyyMMddHHmmss", CultureInfo.InvariantCulture, DateTimeStyles.None, out var time))
            return false;

        var offset = TimeSpan.Zero;
        var zone = text[digits..].Trim();
        if (zone.Length > 0 && zone is not ("Z" or "UTC" or "GMT"))
        {
            zone = zone.Replace(":", "");
            if (zone.Length != 5 || zone[0] is not ('+' or '-') || !int.TryParse(zone.AsSpan(1), NumberStyles.None, CultureInfo.InvariantCulture, out var hhmm))
                return false;
            offset = new TimeSpan(hhmm / 100, hhmm % 100, 0);
            if (offset > TimeSpan.FromHours(14)) return false;
            if (zone[0] == '-') offset = -offset;
        }
        var seconds = new DateTimeOffset(time, TimeSpan.Zero).ToUnixTimeSeconds() - (long)offset.TotalSeconds;
        if (seconds < 0 || seconds >= Latest) return false;
        unixSeconds = seconds;
        return true;
    }

    // By content, not by file name: guides are often served as .xml while being gzipped, or the reverse.
    private static Stream Decompress(Stream input)
    {
        Span<byte> magic = stackalloc byte[6];
        var read = input.ReadAtLeast(magic, magic.Length, throwOnEndOfStream: false);
        input.Position -= read;
        if (read >= 2 && magic[0] == 0x1F && magic[1] == 0x8B) return new GZipStream(input, CompressionMode.Decompress);
        if (read >= 6 && magic.SequenceEqual(new byte[] { 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00 }))
        {
            CheckDictionary(input);
            return new XZStream(input);
        }
        return input;
    }

    private const uint MaxDictionary = 64u * 1024 * 1024; // what "xz -9" uses

    // SharpCompress has no memory limit, so the size the first block asks for is checked here.
    // shortcut: later blocks are not looked at; xz and pixz give every block the same size.
    private static void CheckDictionary(Stream input)
    {
        var start = input.Position;
        var header = new byte[12 + 1024]; // stream header, then the largest block header
        var read = input.ReadAtLeast(header, header.Length, throwOnEndOfStream: false);
        input.Position = start;

        var at = 14; // block header size, then flags
        if (read < at) return; // broken: the decoder will say so
        var flags = header[13];
        if ((flags & 0x40) != 0) Number(); // compressed size
        if ((flags & 0x80) != 0) Number(); // uncompressed size
        for (var filter = 0; filter <= (flags & 3) && at < read; filter++)
        {
            var id = Number();
            var size = Number();
            if (id == 0x21 && size == 1 && at < read)
            {
                var bits = header[at] & 0x3F;
                if (bits >= 40 || (2u | (uint)(bits & 1)) << (bits / 2 + 11) > MaxDictionary)
                    throw new InvalidDataException(L.T("This XZ guide needs more than 64 MB of memory to unpack."));
            }
            at += (int)Math.Min(size, 1024);
        }

        // xz's variable-length number: seven bits a byte, the high bit says there is more.
        ulong Number()
        {
            ulong value = 0;
            for (var shift = 0; at < read && shift < 63; shift += 7)
            {
                var next = header[at++];
                value |= (ulong)(next & 0x7F) << shift;
                if ((next & 0x80) == 0) break;
            }
            return value;
        }
    }

    /// <summary>Fails once more than the limit has been read, in all or for one element, which also stops decompression bombs.</summary>
    private sealed class LimitedStream(Stream inner, long limit) : Stream
    {
        private long _total, _elementStart;

        public void NextElement() => _elementStart = _total;

        public override int Read(byte[] buffer, int offset, int count)
        {
            var read = inner.Read(buffer, offset, count);
            if ((_total += read) > limit || _total - _elementStart > MaxElementBytes) throw new InvalidDataException(L.T("The guide is too large."));
            return read;
        }

        public override bool CanRead => true;
        public override bool CanSeek => false;
        public override bool CanWrite => false;
        public override long Length => throw new NotSupportedException();
        public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
        public override void Flush() { }
        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
        public override void SetLength(long value) => throw new NotSupportedException();
        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();

        protected override void Dispose(bool disposing)
        {
            if (disposing) inner.Dispose();
            base.Dispose(disposing);
        }
    }
}
