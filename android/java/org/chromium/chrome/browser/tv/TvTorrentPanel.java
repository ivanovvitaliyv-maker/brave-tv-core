// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import org.chromium.chrome.R;
import org.chromium.chrome.browser.app.BraveActivity;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabHidingType;
import org.chromium.chrome.browser.tab.TabObserver;
import org.chromium.chrome.browser.tv.presentation.TvAddressEditor;
import org.chromium.chrome.browser.tv.presentation.TvPresentation;
import org.chromium.chrome.browser.tv.torrent.TorrentStreamEngine;
import org.chromium.content_public.browser.LoadUrlParams;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Minimal TV magnet-entry, P2P consent and torrent status presentation. */
final class TvTorrentPanel {
    private final BraveActivity mActivity;
    private final Tab mTab;
    private final Runnable mOnClose;
    private final TabObserver mTabObserver;
    private @Nullable AlertDialog mDialog;
    private @Nullable TvAddressEditor.State mEditorState;
    private @Nullable TvPresentation.Description mStatusText;
    private @Nullable TorrentStreamEngine mEngine;
    private String mStreamUrl = "";
    private boolean mDestroyed;

    TvTorrentPanel(BraveActivity activity, Tab tab, Runnable onClose) {
        mActivity = activity;
        mTab = tab;
        mOnClose = onClose;
        mTabObserver =
                new TabObserver() {
                    @Override
                    public void onHidden(Tab tab, @TabHidingType int type) {
                        closeEngine();
                    }

                    @Override
                    public void onDestroyed(Tab tab) {
                        destroy();
                    }

                    @Override
                    public void onDidFinishNavigationInPrimaryMainFrame(
                            Tab tab, org.chromium.content_public.browser.NavigationHandle navigation) {
                        if (navigation.hasCommitted()
                                && !navigation.isSameDocument()
                                && !mStreamUrl.equals(navigation.getUrl().getSpec())) {
                            closeEngine();
                        }
                    }
                };
        tab.addObserver(mTabObserver);
    }

    void show() {
        if (isUsable()) showEditor();
    }

    /** Dismisses only the current panel. A running stream remains alive while browser controls open. */
    void dismiss() {
        if (mDialog != null) {
            AlertDialog dialog = mDialog;
            mDialog = null;
            dialog.dismiss();
        }
    }

    void destroy() {
        if (mDestroyed) return;
        mDestroyed = true;
        dismiss();
        closeEngine();
        mTab.removeObserver(mTabObserver);
    }

    private boolean isUsable() {
        return !mDestroyed
                && !mActivity.isFinishing()
                && !mActivity.isDestroyed()
                && !mTab.isDestroyed()
                && mActivity.getActivityTab() == mTab
                && !mTab.isIncognito();
    }

    private void showEditor() {
        dismiss();
        TvAddressEditor.State state = new TvAddressEditor.State("");
        mEditorState = state;
        TvAddressEditor.Labels labels =
                new TvAddressEditor.Labels(
                        "Open magnet link",
                        "Paste a magnet link to stream a video.",
                        "Continue",
                        "Clear",
                        "Cancel",
                        "",
                        "magnet:?xt=urn:btih:…",
                        "Magnet link is too long.");
        View content =
                TvAddressEditor.create(
                        mActivity,
                        state,
                        labels,
                        ignored -> {},
                        input -> validateAndConfirm(input),
                        mOnClose);
        AlertDialog dialog =
                new AlertDialog.Builder(mActivity)
                        .setView(content)
                        .setOnCancelListener(ignored -> mOnClose.run())
                        .create();
        dialog.setOnDismissListener(
                ignored -> {
                    if (mDialog == dialog) {
                        mDialog = null;
                        mEditorState = null;
                    }
                    state.clear();
                    TvPresentation.dispose(content);
                });
        dialog.setCanceledOnTouchOutside(false);
        mDialog = dialog;
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(Gravity.CENTER);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            var metrics = mActivity.getResources().getDisplayMetrics();
            window.setLayout(
                    Math.min(
                            Math.round(700 * metrics.density),
                            Math.round(metrics.widthPixels * 0.92f)),
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void validateAndConfirm(String input) {
        if (!isUsable()) return;
        TvMagnetUri parsed = TvMagnetUri.parse(input);
        if (parsed == null) {
            if (mEditorState != null) mEditorState.setError("This magnet link is not supported.");
            return;
        }
        String safeMagnet = buildSafeMagnetUri(parsed);
        dismiss();
        showConsent(safeMagnet, parsed.getDisplayName());
    }

    private static String buildSafeMagnetUri(TvMagnetUri parsed) {
        StringBuilder result = new StringBuilder("magnet:?xt=").append(Uri.encode(parsed.getExactTopic()));
        if (!parsed.getDisplayName().isEmpty()) {
            result.append("&dn=").append(Uri.encode(parsed.getDisplayName()));
        }
        for (String tracker : parsed.getTrackers()) {
            result.append("&tr=").append(Uri.encode(tracker));
        }
        return result.toString();
    }

    private void showConsent(String magnet, String displayName) {
        String title = displayName.isEmpty() ? "Torrent video" : displayName;
        List<TvPresentation.PanelEntry> entries = new ArrayList<>();
        entries.add(new TvPresentation.Description(title, true));
        entries.add(
                new TvPresentation.Description(
                        "BitTorrent may upload pieces from this device to other peers. "
                                + "Only stream content you have permission to access.",
                        false));
        entries.add(
                new TvPresentation.Description(
                        TvVpnProtection.isReady()
                                ? "Proton VPN protection is active."
                                : "A connected Proton VPN tunnel is required before any torrent traffic.",
                        true));
        entries.add(
                new TvPresentation.ActionRow(
                        List.of(
                                new TvPresentation.Action(
                                        "Start stream",
                                        true,
                                        () -> startEngine(magnet),
                                        1),
                                new TvPresentation.Action(
                                        "Cancel", true, mOnClose, 2))));
        showPanel("Start torrent stream", "Private, VPN-protected playback", entries, 1, mOnClose);
    }

    private void startEngine(String magnet) {
        if (!isUsable()) return;
        dismiss();
        closeEngine();
        List<TvPresentation.PanelEntry> entries = new ArrayList<>();
        mStatusText = new TvPresentation.Description("Resolving magnet link…", true);
        entries.add(mStatusText);
        entries.add(
                new TvPresentation.ActionRow(
                        List.of(new TvPresentation.Action("Cancel", true, mOnClose, 2))));
        showPanel("Torrent stream", "Preparing video", entries, 2, mOnClose);

        mEngine = new TorrentStreamEngine(mActivity, TvVpnProtection::isReady);
        mEngine.start(
                magnet,
                true,
                new TorrentStreamEngine.Listener() {
                    @Override
                    public void onStatus(TorrentStreamEngine.Status status) {
                        if (mDestroyed || mStatusText == null) return;
                        mStatusText.setText(
                                String.format(
                                        Locale.ROOT,
                                        "%s · %d%% · %s/s · %d peers",
                                        status.title,
                                        Math.round(status.progress * 100f),
                                        formatRate(status.downloadBytesPerSecond),
                                        status.peers));
                    }

                    @Override
                    public void onStreamReady(String url, String title, long sizeBytes) {
                        if (!isUsable()) {
                            closeEngine();
                            return;
                        }
                        mStreamUrl = url;
                        dismiss();
                        mTab.loadUrl(new LoadUrlParams(url));
                    }

                    @Override
                    public void onError(String message) {
                        if (mDestroyed || mStatusText == null) return;
                        mStatusText.setText(message);
                    }
                });
    }

    private static String formatRate(int bytesPerSecond) {
        if (bytesPerSecond >= 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f MB", bytesPerSecond / (1024f * 1024f));
        }
        if (bytesPerSecond >= 1024) {
            return String.format(Locale.ROOT, "%.0f KB", bytesPerSecond / 1024f);
        }
        return bytesPerSecond + " B";
    }

    private void showPanel(
            String title,
            String subtitle,
            List<TvPresentation.PanelEntry> entries,
            int preferredKey,
            Runnable onCancel) {
        View content =
                TvPresentation.panel(
                        mActivity,
                        title,
                        subtitle,
                        mActivity.getString(R.string.brave_tv_panel_back_hint),
                        List.copyOf(entries),
                        preferredKey,
                        false,
                        () -> {});
        AlertDialog dialog =
                new AlertDialog.Builder(mActivity)
                        .setView(content)
                        .setOnCancelListener(ignored -> onCancel.run())
                        .create();
        dialog.setOnDismissListener(
                ignored -> {
                    if (mDialog == dialog) mDialog = null;
                    TvPresentation.dispose(content);
                });
        dialog.setCanceledOnTouchOutside(false);
        mDialog = dialog;
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            var metrics = mActivity.getResources().getDisplayMetrics();
            window.setLayout(
                    Math.min(
                            Math.round(540 * metrics.density),
                            Math.round(metrics.widthPixels * 0.92f)),
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void closeEngine() {
        if (mEngine != null) {
            mEngine.close();
            mEngine = null;
        }
    }
}
