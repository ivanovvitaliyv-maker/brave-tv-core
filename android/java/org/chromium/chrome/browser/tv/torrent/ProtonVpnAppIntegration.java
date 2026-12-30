// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv.torrent;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

/**
 * Launches the official Proton VPN app and provides a fail-closed process-route check.
 *
 * <p>Android's public SDK does not expose the active VpnService owner package or the system
 * lockdown setting to ordinary apps. The user must therefore select Proton VPN as Android's
 * Always-on VPN, enable "Block connections without VPN", connect Proton, and confirm its
 * connected state when returning here. This class independently verifies that this app's
 * default network is a VPN; it deliberately does not claim that this public API proves the
 * VPN provider identity or lockdown configuration.
 */
public final class ProtonVpnAppIntegration implements JlibtorrentTorrentEngine.NetworkGuard {
    public static final String PROTON_PACKAGE = "ch.protonvpn.android";

    private final Context mContext;
    private final ConnectivityManager mConnectivityManager;
    private volatile boolean mUserConfirmedProtonConnection;
    // Bind confirmation to the exact VPN Network observed on return from Proton. If Android
    // replaces the tunnel (including a switch to another VPN), confirmation expires.
    private volatile Network mConfirmedVpnNetwork;

    public ProtonVpnAppIntegration(Context context) {
        if (context == null) throw new IllegalArgumentException("Context is required");
        mContext = context.getApplicationContext();
        mConnectivityManager =
                (ConnectivityManager) mContext.getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    /** Returns true only when the official Proton VPN package is installed and visible. */
    public boolean isProtonVpnInstalled() {
        try {
            PackageManager packageManager = mContext.getPackageManager();
            if (Build.VERSION.SDK_INT >= 33) {
                packageManager.getPackageInfo(
                        PROTON_PACKAGE, PackageManager.PackageInfoFlags.of(0));
            } else {
                packageManager.getPackageInfo(PROTON_PACKAGE, 0);
            }
            return true;
        } catch (PackageManager.NameNotFoundException | RuntimeException exception) {
            return false;
        }
    }

    /**
     * Checks the active default network used by this app process.
     *
     * <p>If Brave TV is excluded by Proton split tunneling, its default network will not satisfy
     * this check and torrent activity remains blocked.
     */
    private Network getActiveVpnNetwork() {
        if (mConnectivityManager == null) return null;
        try {
            Network activeNetwork = mConnectivityManager.getActiveNetwork();
            if (activeNetwork == null) return null;
            NetworkCapabilities capabilities =
                    mConnectivityManager.getNetworkCapabilities(activeNetwork);
            if (capabilities == null
                    || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return null;
            }
            return activeNetwork;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    public boolean isVpnNetworkActive() {
        return getActiveVpnNetwork() != null;
    }

    /**
     * Called only after the user confirms Proton displays Connected in its own app.
     *
     * <p>The Android public SDK confirms that this process is on a VPN transport, but does not
     * expose the VPN provider package or the lockdown setting to ordinary apps. This therefore
     * records the exact VPN Network observed at confirmation; it is not cryptographic proof that
     * the provider is Proton. Android Always-on + lockdown remains the system-level leak barrier.
     */
    public boolean confirmProtonConnection() {
        Network activeVpn = getActiveVpnNetwork();
        boolean confirmed = isProtonVpnInstalled() && activeVpn != null;
        mConfirmedVpnNetwork = confirmed ? activeVpn : null;
        mUserConfirmedProtonConnection = confirmed;
        return confirmed;
    }

    public void clearProtonConfirmation() {
        mUserConfirmedProtonConnection = false;
        mConfirmedVpnNetwork = null;
    }

    @Override
    public boolean isVpnConnectedAndProtectingProcess() {
        Network confirmed = mConfirmedVpnNetwork;
        Network active = getActiveVpnNetwork();
        return mUserConfirmedProtonConnection
                && confirmed != null
                && confirmed.equals(active)
                && isProtonVpnInstalled();
    }

    /** Opens the official Proton VPN app. Returns false if Android cannot launch it. */
    public boolean openProtonVpn(Activity activity) {
        if (activity == null || !isProtonVpnInstalled()) return false;
        try {
            Intent launchIntent =
                    activity.getPackageManager().getLaunchIntentForPackage(PROTON_PACKAGE);
            if (launchIntent == null) return false;
            activity.startActivity(launchIntent);
            return true;
        } catch (ActivityNotFoundException | SecurityException exception) {
            return false;
        }
    }

    /** Opens Android's system VPN settings so the user can enable Always-on and lockdown. */
    public boolean openAndroidVpnSettings(Activity activity) {
        if (activity == null) return false;
        try {
            activity.startActivity(new Intent(Settings.ACTION_VPN_SETTINGS));
            return true;
        } catch (ActivityNotFoundException | SecurityException exception) {
            return false;
        }
    }

    /** Opens Proton's official download page if the app is not installed. */
    public boolean openOfficialInstallPage(Activity activity) {
        if (activity == null) return false;
        Intent intent = new Intent(
                Intent.ACTION_VIEW, Uri.parse("https://protonvpn.com/download-android"));
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException exception) {
            return false;
        }
    }
}
