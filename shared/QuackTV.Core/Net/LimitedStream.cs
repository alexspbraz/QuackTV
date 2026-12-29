namespace QuackTV.Core.Net;

/// <summary>Fails once more than the limit has been read, in all or for one element, which also stops decompression bombs.</summary>
internal sealed class LimitedStream(Stream inner, long limit, string tooLarge) : Stream
{
    private const long MaxElementBytes = 16L * 1024 * 1024; // each one is held in memory whole
    private long _total, _elementStart;

    public void NextElement() => _elementStart = _total;

    public override int Read(byte[] buffer, int offset, int count)
    {
        var read = inner.Read(buffer, offset, count);
        if ((_total += read) > limit || _total - _elementStart > MaxElementBytes) throw new InvalidDataException(tooLarge);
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
