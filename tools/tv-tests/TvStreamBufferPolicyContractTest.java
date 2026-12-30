import org.chromium.chrome.browser.tv.TvStreamBufferPolicy;

/** Host-JVM tests for movie-time buffering, startup gating and hourglass hysteresis. */
public final class TvStreamBufferPolicyContractTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equal(long actual, long expected, String message) {
        check(actual == expected, message + ": " + actual);
    }

    public static void main(String[] args) {
        equal(TvStreamBufferPolicy.INITIAL_START_BUFFER_MS, 150_000L,
                "playback must wait for two and a half minutes");
        equal(TvStreamBufferPolicy.TARGET_BUFFER_MS, 300_000L,
                "steady-state target is five minutes");
        equal(TvStreamBufferPolicy.MIN_TARGET_BUFFER_MS, 270_000L,
                "target lower tolerance is thirty seconds");
        equal(TvStreamBufferPolicy.MAX_TARGET_BUFFER_MS, 330_000L,
                "target upper tolerance is thirty seconds");
        check(TvStreamBufferPolicy.shouldStartPlayback(150_000L),
                "start at exactly 2:30 buffered");
        check(!TvStreamBufferPolicy.shouldStartPlayback(149_999L),
                "do not start before 2:30");
        check(TvStreamBufferPolicy.shouldStartPlayback(60_000L, 60_000L),
                "a fully buffered one-minute movie must not wait for 2:30");
        check(!TvStreamBufferPolicy.shouldStartPlayback(59_999L, 60_000L),
                "short movie waits until its full duration is buffered");
        check(TvStreamBufferPolicy.isFullyBuffered(60_000L, 60_000L),
                "fully buffered movie is recognized");
        check(!TvStreamBufferPolicy.isFullyBuffered(59_999L, 60_000L),
                "partially buffered movie is not treated as complete");
        check(!TvStreamBufferPolicy.shouldShowLowBufferIndicator(false, 120_000L),
                "hourglass stays hidden at two minutes");
        check(TvStreamBufferPolicy.shouldShowLowBufferIndicator(false, 119_999L),
                "hourglass appears below two minutes");
        check(TvStreamBufferPolicy.shouldShowLowBufferIndicator(true, 239_999L),
                "visible hourglass remains until four minutes");
        check(!TvStreamBufferPolicy.shouldShowLowBufferIndicator(true, 240_000L),
                "hourglass disappears at four minutes");
        check(TvStreamBufferPolicy.bufferedAheadMs(240_000L, 90_000L) == 150_000L,
                "buffer duration is measured ahead of playhead");
        check(TvStreamBufferPolicy.bufferedAheadMs(-1L, 0L) == 0L,
                "unknown buffered position is safe");
        System.out.println("TV stream buffer policy: 16 assertions passed.");
    }
}
