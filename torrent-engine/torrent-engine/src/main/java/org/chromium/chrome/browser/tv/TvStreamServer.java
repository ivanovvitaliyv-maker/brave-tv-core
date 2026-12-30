// Compile-only contract shim for the isolated torrent-engine Gradle check.
// The production Brave build compiles the real TvStreamServer.java from android/java.
package org.chromium.chrome.browser.tv;

import java.io.IOException;

public final class TvStreamServer {
    private TvStreamServer() {}

    public interface StreamSource extends AutoCloseable {
        long size() throws IOException;
        String mimeType();
        int readAt(long position, byte[] buffer, int offset, int length) throws IOException;
        @Override default void close() {}
    }
}
