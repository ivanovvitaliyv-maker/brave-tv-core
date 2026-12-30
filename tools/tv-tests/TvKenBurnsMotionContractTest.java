import org.chromium.chrome.browser.tv.TvKenBurnsMotion;

/** Host-JVM regression tests for bounded poster-only Ken Burns motion. */
public final class TvKenBurnsMotionContractTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void near(float actual, float expected, String message) {
        check(Math.abs(actual - expected) < 0.0001f, message + ": " + actual);
    }

    public static void main(String[] args) {
        near(TvKenBurnsMotion.scale(0.0f), 1.0f, "motion begins at native scale");
        near(TvKenBurnsMotion.scale(1.0f), 1.08f, "zoom is capped at eight percent");
        near(TvKenBurnsMotion.scale(0.5f), 1.04f, "zoom progresses smoothly");
        near(TvKenBurnsMotion.scale(-1.0f), 1.0f, "scale clamps low");
        near(TvKenBurnsMotion.scale(2.0f), 1.08f, "scale clamps high");
        near(TvKenBurnsMotion.translationX(0.0f, 1000.0f), -15.0f,
                "pan starts within one-and-a-half percent");
        near(TvKenBurnsMotion.translationX(0.5f, 1000.0f), 0.0f,
                "pan crosses centre");
        near(TvKenBurnsMotion.translationX(1.0f, 1000.0f), 15.0f,
                "pan remains subtle and bounded");
        System.out.println("TV Ken Burns motion contract: 8 assertions passed.");
    }
}
