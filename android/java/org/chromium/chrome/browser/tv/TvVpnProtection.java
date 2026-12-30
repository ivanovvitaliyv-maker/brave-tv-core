// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

/**
 * Narrow bridge from the public TV browser to the private Proton VPN integration.
 *
 * <p>The default is deliberately fail-closed. A private implementation must install a provider
 * that reports true only after the Android VPN tunnel is connected and protecting this process.
 */
public final class TvVpnProtection {
    public interface Provider {
        boolean isConnectedAndProtectingProcess();
    }

    private static volatile Provider sProvider = () -> false;

    private TvVpnProtection() {}

    public static void setProvider(Provider provider) {
        sProvider = provider == null ? () -> false : provider;
    }

    public static boolean isReady() {
        try {
            return sProvider.isConnectedAndProtectingProcess();
        } catch (RuntimeException exception) {
            return false;
        }
    }
}
