package org.chromium.chrome.browser.tv.torrent;

/** Host-JVM transition tests for the adaptive VPN policy. */
public final class AdaptiveVpnPolicyTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        AdaptiveVpnPolicy policy = new AdaptiveVpnPolicy();
        check(policy.onDownloadRate(0) == AdaptiveVpnPolicy.Action.NONE,
                "monitoring must not begin before playback");
        check(policy.onPlaybackStarted(true) == AdaptiveVpnPolicy.Action.DISCONNECT_VPN,
                "an already-active VPN is disconnected only after playback starts");
        check(policy.onPlaybackStarted(true) == AdaptiveVpnPolicy.Action.NONE,
                "playback start is handled once");
        check(policy.onDownloadRate(80 * 1024L) == AdaptiveVpnPolicy.Action.NONE,
                "healthy direct throughput keeps VPN off");
        check(policy.onDownloadRate(49_000L) == AdaptiveVpnPolicy.Action.NONE,
                "one low sample is not enough to switch");
        check(policy.onDownloadRate(51_000L) == AdaptiveVpnPolicy.Action.NONE,
                "a recovered sample resets the low-speed streak");
        check(policy.onDownloadRate(20_000L) == AdaptiveVpnPolicy.Action.NONE,
                "first consecutive low sample does not switch");
        check(policy.onDownloadRate(30_000L) == AdaptiveVpnPolicy.Action.NONE,
                "second consecutive low sample does not switch");
        check(policy.onDownloadRate(40_000L) == AdaptiveVpnPolicy.Action.CONNECT_VPN,
                "third consecutive sample below 50 KB/s connects VPN");
        check(policy.isConnectRequested(), "connect transition is latched");
        check(policy.onDownloadRate(0) == AdaptiveVpnPolicy.Action.NONE,
                "VPN is not repeatedly toggled while connection is pending");
        check(policy.onDownloadRate(900_000L) == AdaptiveVpnPolicy.Action.NONE,
                "recovered throughput never turns VPN back off in the same session");

        AdaptiveVpnPolicy alreadyDirect = new AdaptiveVpnPolicy();
        check(alreadyDirect.onPlaybackStarted(false) == AdaptiveVpnPolicy.Action.NONE,
                "already-direct playback leaves VPN untouched");
        check(alreadyDirect.onDownloadRate(1) == AdaptiveVpnPolicy.Action.NONE,
                "first low sample waits");
        alreadyDirect.stop();
        check(alreadyDirect.onDownloadRate(1) == AdaptiveVpnPolicy.Action.NONE,
                "stopped sessions cannot trigger a VPN connection");

        System.out.println("Adaptive VPN policy: 14 assertions passed.");
    }
}
