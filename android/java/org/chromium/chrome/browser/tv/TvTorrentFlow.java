// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;

import org.chromium.chrome.browser.app.BraveActivity;
import org.chromium.chrome.browser.tv.torrent.JlibtorrentTorrentEngine;
import org.chromium.chrome.browser.tv.torrent.ProtonVpnAppIntegration;
import org.chromium.chrome.browser.tv.torrent.TvTorrentStreamSource;

import java.util.List;
import java.util.Locale;

/**
 * Consent, metadata selection and hand-off for the native Media3 torrent player.
 *
 * <p>The caller supplies the product's VPN process-protection guard. There is deliberately no
 * Proton SDK or authentication implementation in this public Brave source tree.
 */
public final class TvTorrentFlow implements AutoCloseable {
    private final BraveActivity mActivity;
    private final JlibtorrentTorrentEngine.NetworkGuard mNetworkGuard;
    private final String mMagnetUri;
    private @Nullable JlibtorrentTorrentEngine mEngine;
    private @Nullable ProtonVpnAppIntegration mProtonIntegration;
    private boolean mAwaitingProtonReturn;
    private @Nullable AlertDialog mDialog;
    private @Nullable JlibtorrentTorrentEngine.VideoFile mSelected;
    private boolean mClosed;
    private boolean mTransferredToPlayer;
    private final LifecycleEventObserver mLifecycleObserver =
            (owner, event) -> {
                if (event == Lifecycle.Event.ON_STOP && !mTransferredToPlayer && mEngine != null) {
                    mEngine.pause();
                } else if (event == Lifecycle.Event.ON_START && mAwaitingProtonReturn) {
                    mAwaitingProtonReturn = false;
                    handleProtonReturn();
                } else if (event == Lifecycle.Event.ON_START
                        && !mTransferredToPlayer && mEngine != null) {
                    mEngine.resume();
                } else if (event == Lifecycle.Event.ON_DESTROY) {
                    close();
                }
            };

    private TvTorrentFlow(
            BraveActivity activity,
            String magnetUri,
            JlibtorrentTorrentEngine.NetworkGuard networkGuard) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || networkGuard == null || magnetUri == null) {
            throw new IllegalArgumentException("A live activity, magnet URI and VPN guard are required");
        }
        mActivity = activity;
        mMagnetUri = magnetUri;
        mNetworkGuard = networkGuard;
        mActivity.getLifecycle().addObserver(mLifecycleObserver);
    }

    /**
     * Starts the torrent flow with the official Proton VPN Android app as the required provider.
     * The user is sent to Proton for connection and must confirm its connected state on return.
     */
    public static TvTorrentFlow open(BraveActivity activity, String magnetUri) {
        ProtonVpnAppIntegration proton =
                new ProtonVpnAppIntegration(activity == null ? null : activity.getApplicationContext());
        TvTorrentFlow flow = new TvTorrentFlow(activity, magnetUri, proton);
        flow.mProtonIntegration = proton;
        flow.requestProtonProtection();
        return flow;
    }

    private void requestProtonProtection() {
        if (mClosed || mProtonIntegration == null) return;
        if (!mProtonIntegration.isProtonVpnInstalled()) {
            showDialog(new AlertDialog.Builder(mActivity)
                    .setTitle("Proton VPN required")
                    .setMessage("Install the official Proton VPN app first. Torrent networking stays blocked until Proton is installed and connected.")
                    .setPositiveButton("Get Proton VPN", (dialog, which) -> {
                        mAwaitingProtonReturn = true;
                        if (!mProtonIntegration.openOfficialInstallPage(mActivity)) {
                            mAwaitingProtonReturn = false;
                            showError("Unable to open Proton's official download page.");
                        }
                    })
                    .setNegativeButton("Cancel", (dialog, which) -> close())
                    .create());
            return;
        }
        mProtonIntegration.clearProtonConfirmation();
        // If a VPN is already active, go straight to explicit Proton confirmation rather than
        // forcing the user to reopen the Proton app on every torrent launch.
        if (mProtonIntegration.isVpnNetworkActive()) {
            handleProtonReturn();
            return;
        }
        showDialog(new AlertDialog.Builder(mActivity)
                .setTitle("Connect Proton VPN")
                .setMessage("Connect using the official Proton VPN app. In Android VPN settings, select Proton as Always-on VPN and enable \"Block connections without VPN\". Also make sure Brave TV is not excluded by Proton split tunneling. Return here after connecting.")
                .setPositiveButton("Open Proton VPN", (dialog, which) -> {
                    mAwaitingProtonReturn = true;
                    if (!mProtonIntegration.openProtonVpn(mActivity)) {
                        mAwaitingProtonReturn = false;
                        showError("Unable to open the installed Proton VPN app.");
                    }
                })
                .setNeutralButton("Android VPN settings", (dialog, which) -> {
                    mAwaitingProtonReturn = true;
                    if (!mProtonIntegration.openAndroidVpnSettings(mActivity)) {
                        mAwaitingProtonReturn = false;
                        showError("Unable to open Android VPN settings.");
                    }
                })
                .setNegativeButton("Cancel", (dialog, which) -> close())
                .create());
    }

    private void handleProtonReturn() {
        if (mClosed || mProtonIntegration == null) return;
        if (!mProtonIntegration.isProtonVpnInstalled()) {
            requestProtonProtection();
            return;
        }
        if (!mProtonIntegration.isVpnNetworkActive()) {
            requestProtonProtection();
            return;
        }
        showDialog(new AlertDialog.Builder(mActivity)
                .setTitle("Confirm Proton connection")
                .setMessage("Android reports that Brave TV's default network is a VPN. Android does not expose the VPN provider identity or lockdown state to ordinary apps. Confirm that the official Proton VPN app itself shows Connected, that Proton is selected as Always-on VPN, and that Block connections without VPN is enabled.")
                .setPositiveButton("Proton is connected", (dialog, which) -> {
                    if (mProtonIntegration != null
                            && mProtonIntegration.confirmProtonConnection()) {
                        if (mTransferredToPlayer && mEngine != null) {
                            // A replacement VPN network requires a fresh Proton confirmation.
                            // Resume the existing torrent session; do not create a second engine.
                            mEngine.resume();
                            mActivity.getLifecycle().removeObserver(mLifecycleObserver);
                        } else {
                            requestP2pConsent();
                        }
                    } else {
                        showError("The VPN route is no longer active. Torrent networking remains blocked.");
                        requestProtonProtection();
                    }
                })
                .setNegativeButton("Not connected", (dialog, which) -> requestProtonProtection())
                .setOnCancelListener(dialog -> requestProtonProtection())
                .create());
    }

    /** Starts the flow; P2P upload consent is requested before creating a torrent session. */
    public static TvTorrentFlow open(
            BraveActivity activity,
            String magnetUri,
            JlibtorrentTorrentEngine.NetworkGuard networkGuard) {
        TvTorrentFlow flow = new TvTorrentFlow(activity, magnetUri, networkGuard);
        flow.requestP2pConsent();
        return flow;
    }

    private void requestP2pConsent() {
        showDialog(
                new AlertDialog.Builder(mActivity)
                        .setTitle("Torrent sharing")
                        .setMessage(
                                "Torrent playback uses peer-to-peer networking. Other peers may "
                                        + "receive pieces from this device while it downloads. "
                                        + "Continue only while VPN protection is active.")
                        .setPositiveButton("Agree and continue", (dialog, which) -> startEngine())
                        .setNegativeButton("Cancel", (dialog, which) -> close())
                        .create());
    }

    private void startEngine() {
        if (mClosed) return;
        mEngine = new JlibtorrentTorrentEngine(
                mActivity, mNetworkGuard, new JlibtorrentTorrentEngine.Listener() {
                    @Override
                    public void onMetadata(List<JlibtorrentTorrentEngine.VideoFile> files) {
                        showFilePicker(files);
                    }

                    @Override
                    public void onReady(TvTorrentStreamSource source) {
                        if (mClosed || mActivity.isFinishing() || mActivity.isDestroyed()) {
                            source.close();
                            return;
                        }
                        JlibtorrentTorrentEngine.VideoFile selected = mSelected;
                        if (selected == null) {
                            source.close();
                            showError("Select a video file before playback can start.");
                            return;
                        }
                        mTransferredToPlayer = true;
                        mActivity.getLifecycle().removeObserver(mLifecycleObserver);
                        mDialog = null;
                        try {
                            TvVideoPlayerDialog.showTorrent(
                                    mActivity, source, selected.name, null, selected.name);
                        } catch (RuntimeException failure) {
                            source.close();
                            mTransferredToPlayer = false;
                            showError("Unable to open the Media3 torrent player.");
                        }
                    }

                    @Override
                    public void onStatus(JlibtorrentTorrentEngine.Status status) {
                        // Status is intentionally kept in the engine API for the TV transfer UI.
                    }

                    @Override
                    public void onError(String message) {
                        showError(message);
                    }
                });
        mEngine.start(mMagnetUri, true);
    }

    private void showFilePicker(List<JlibtorrentTorrentEngine.VideoFile> files) {
        if (mClosed || files == null || files.isEmpty()) {
            close();
            return;
        }
        CharSequence[] labels = new CharSequence[files.size()];
        for (int i = 0; i < files.size(); i++) {
            JlibtorrentTorrentEngine.VideoFile file = files.get(i);
            labels[i] = file.name + "  •  " + formatSize(file.sizeBytes);
        }
        AlertDialog picker = new AlertDialog.Builder(mActivity)
                .setTitle("Choose a video")
                .setItems(labels, (dialog, which) -> {
                    if (mClosed || which < 0 || which >= files.size()) return;
                    mSelected = files.get(which);
                    if (mDialog != null) {
                        AlertDialog selectedDialog = mDialog;
                        mDialog = null;
                        selectedDialog.dismiss();
                    }
                    if (mEngine != null) mEngine.selectVideoFile(mSelected.index);
                })
                .setOnCancelListener(dialog -> close())
                .create();
        showDialog(picker);
    }

    private void showError(String message) {
        if (mClosed || mActivity.isFinishing() || mActivity.isDestroyed()) return;
        boolean canResume = mTransferredToPlayer && mEngine != null;
        AlertDialog.Builder builder = new AlertDialog.Builder(mActivity)
                .setTitle("Torrent")
                .setMessage(message);
        if (canResume) {
            if (mProtonIntegration != null) {
                builder.setPositiveButton("Reconnect Proton VPN", (dialog, which) -> {
                    mActivity.getLifecycle().addObserver(mLifecycleObserver);
                    requestProtonProtection();
                });
            } else {
                builder.setPositiveButton("Retry after VPN reconnect", (dialog, which) -> {
                    if (mEngine != null) mEngine.resume();
                });
            }
            builder.setNegativeButton("Stop", (dialog, which) -> close());
        } else {
            builder.setPositiveButton("OK", (dialog, which) -> close());
        }
        showDialog(builder.create());
    }

    private void showDialog(AlertDialog dialog) {
        if (mClosed || mActivity.isFinishing() || mActivity.isDestroyed()) {
            dialog.dismiss();
            return;
        }
        if (mDialog != null) mDialog.dismiss();
        mDialog = dialog;
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double value = bytes;
        String[] units = {"KB", "MB", "GB", "TB"};
        int unit = -1;
        do {
            value /= 1024.0;
            unit++;
        } while (value >= 1024.0 && unit < units.length - 1);
        return String.format(Locale.ROOT, "%.1f %s", value, units[unit]);
    }

    @Override
    public void close() {
        if (mClosed) return;
        mClosed = true;
        mActivity.getLifecycle().removeObserver(mLifecycleObserver);
        if (mDialog != null) {
            mDialog.dismiss();
            mDialog = null;
        }
        // The player source and flow share this engine. Closing the flow must stop the
        // torrent even after hand-off; the source's later close is idempotent.
        if (mEngine != null) {
            mEngine.close();
            mEngine = null;
        }
    }
}
