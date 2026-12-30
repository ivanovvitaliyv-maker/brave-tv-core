import org.chromium.chrome.browser.tv.TvMediaSeekSettings;

/** Host-JVM regression tests for selectable TV media seek intervals. */
public final class TvMediaSeekSettingsContractTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check(TvMediaSeekSettings.DEFAULT_SECONDS == 10, "default should remain minimal");
        check(TvMediaSeekSettings.toMillis(10) == 10000L, "10 second step");
        check(TvMediaSeekSettings.toMillis(30) == 30000L, "30 second step");
        check(TvMediaSeekSettings.toMillis(60) == 60000L, "60 second step");
        check(TvMediaSeekSettings.normalize(45) == 10, "invalid values reset to default");
        check(TvMediaSeekSettings.optionIndex(30) == 1, "30 second selection index");
        check(TvMediaSeekSettings.optionIndex(60) == 2, "60 second selection index");
        check(TvMediaSeekSettings.secondsForOption(2) == 60, "selection maps to 60 seconds");
        check("Seek interval · 30s".equals(TvMediaSeekSettings.label(30)),
                "compact selected interval label");
        System.out.println("9 seek settings assertions passed.");
    }
}
