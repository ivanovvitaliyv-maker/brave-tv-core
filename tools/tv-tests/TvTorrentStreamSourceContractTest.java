import org.chromium.chrome.browser.tv.torrent.TvTorrentStreamSource;
import org.chromium.chrome.browser.tv.TvStreamServer;

import java.io.IOException;
import java.util.Arrays;

/** Host-JVM tests for the verified random-access source consumed by Media3. */
public final class TvTorrentStreamSourceContractTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static final class FakeReader implements TvTorrentStreamSource.VerifiedReader, TvTorrentStreamSource.PausableReader {
        final byte[] bytes;
        boolean closed;
        boolean paused;
        int reads;
        FakeReader(byte[] bytes) { this.bytes = bytes; }
        @Override public long size() { return bytes.length; }
        @Override public int readAt(long position, byte[] target, int offset, int length)
                throws IOException {
            if (closed) throw new IOException("closed");
            reads++;
            if (position >= bytes.length) return -1;
            int count = (int) Math.min(length, bytes.length - position);
            System.arraycopy(bytes, (int) position, target, offset, count);
            return count;
        }
        @Override public void pause() { paused = true; }
        @Override public void resume() { paused = false; }
        @Override public void close() { closed = true; }
    }

    public static void main(String[] args) throws Exception {
        byte[] payload = new byte[] {10, 20, 30, 40, 50, 60};
        FakeReader reader = new FakeReader(payload);
        TvTorrentStreamSource source = new TvTorrentStreamSource(reader, "video/mp4");
        check(source instanceof TvStreamServer.StreamSource, "must implement the existing stream contract");
        check(source.size() == payload.length, "size must be stable");
        check("video/mp4".equals(source.mimeType()), "MIME type must be preserved");

        byte[] out = new byte[8];
        int n = source.readAt(2, out, 1, 4);
        check(n == 4, "positional read returns requested available bytes");
        check(Arrays.equals(new byte[] {30, 40, 50, 60}, Arrays.copyOfRange(out, 1, 5)),
                "read must map exact file offsets");
        check(source.readAt(payload.length, out, 0, out.length) == -1, "EOF only at real file end");
        check(source.readAt(0, out, 0, 0) == 0, "zero-length read is harmless");

        boolean invalidPosition = false;
        try { source.readAt(-1, out, 0, 1); }
        catch (IOException expected) { invalidPosition = true; }
        check(invalidPosition, "negative positions are rejected");

        boolean invalidRange = false;
        try { source.readAt(0, out, 7, 2); }
        catch (IndexOutOfBoundsException expected) { invalidRange = true; }
        check(invalidRange, "invalid destination ranges are rejected");

        source.pause();
        check(reader.paused, "pause must reach the backend");
        source.resume();
        check(!reader.paused, "resume must reach the backend");

        source.close();
        source.close();
        check(reader.closed, "close releases backend session exactly once");
        boolean closedRead = false;
        try { source.readAt(0, out, 0, 1); }
        catch (IOException expected) { closedRead = true; }
        check(closedRead, "closed source rejects new reads");

        boolean emptyRejected = false;
        try { new TvTorrentStreamSource(new FakeReader(new byte[0]), "video/mp4"); }
        catch (IOException expected) { emptyRejected = true; }
        check(emptyRejected, "empty selections are rejected");
        System.out.println("Media3 torrent stream source contract: 12 assertions passed.");
    }
}
