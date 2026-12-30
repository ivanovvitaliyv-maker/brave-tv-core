package org.chromium.chrome.browser.tv.torrent;

/** Host-JVM tests for playback-scoped VPN transitions. */
public final class AdaptiveVpnPolicyTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        AdaptiveVpnPolicy policy = new AdaptiveVpnPolicy();
        check(policy.shouldKeepVpnOff() == false, "VPN policy is idle before buffering");
        check(policy.onBufferingStarted(true) == AdaptiveVpnPolicy.Action.DISCONNECT_VPN,
                "active VPN is disconnected as soon as buffering starts");
        check(policy.shouldKeepVpnOff(), "VPN remains off during buffering and playback");
        check(policy.onBufferingStarted(true) == AdaptiveVpnPolicy.Action.NONE,
                "buffering transition occurs only once");
        check(policy.onSessionEnded() == AdaptiveVpnPolicy.Action.RESTORE_PREVIOUS_VPN,
                "previous VPN state is restored after the session ends");
        check(!policy.shouldKeepVpnOff(), "session end releases VPN-off hold");
        check(policy.onSessionEnded() == AdaptiveVpnPolicy.Action.NONE,
                "VPN restore action is emitted only once");
        check(policy.onBufferingStarted(true) == AdaptiveVpnPolicy.Action.NONE,
                "ended session cannot restart");

        AdaptiveVpnPolicy directSession = new AdaptiveVpnPolicy();
        check(directSession.onBufferingStarted(false) == AdaptiveVpnPolicy.Action.NONE,
                "already-disconnected VPN requires no transition");
        check(directSession.shouldKeepVpnOff(), "VPN stays off for an already-direct session");
        check(directSession.onSessionEnded() == AdaptiveVpnPolicy.Action.NONE,
                "do not turn on a VPN that was off before playback");

        System.out.println("Playback-scoped VPN policy: 11 assertions passed.");
    }
}
