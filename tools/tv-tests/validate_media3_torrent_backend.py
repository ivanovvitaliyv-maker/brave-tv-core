#!/usr/bin/env python3
"""Static integration guards for the Media3-native torrent engine."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


engine = read("android/java/org/chromium/chrome/browser/tv/torrent/JlibtorrentTorrentEngine.java")
source = read("android/java/org/chromium/chrome/browser/tv/torrent/TvTorrentStreamSource.java")
flow = read("android/java/org/chromium/chrome/browser/tv/TvTorrentFlow.java")
proton = read("android/java/org/chromium/chrome/browser/tv/torrent/ProtonVpnAppIntegration.java")
manifest = read("android/java/AndroidManifest.xml")
external_nav = read("android/java/org/chromium/chrome/browser/externalnav/BraveExternalNavigationHandler.java")
player = read("android/java/org/chromium/chrome/browser/tv/TvVideoPlayerDialog.java")
data_source = read("android/java/org/chromium/chrome/browser/tv/TvTorrentDataSource.java")

isolated_build = read("torrent-engine/torrent-engine/build.gradle.kts")
stream_shim = read("torrent-engine/torrent-engine/src/main/java/org/chromium/chrome/browser/tv/TvStreamServer.java")

checks = {
    "isolated Gradle target excludes unrelated Chromium TV sources": "../../android/java/org/chromium/chrome/browser/tv/torrent" in isolated_build and "../../android/java/org/chromium/chrome/browser/tv\")" not in isolated_build and "StreamSource extends AutoCloseable" in stream_shim,
    "backend implements verified random-access reader": "implements TvTorrentStreamSource.VerifiedReader" in engine,
    "backend exposes pause and resume": "TvTorrentStreamSource.PausableReader" in engine and "void pause()" in engine and "void resume()" in engine,
    "metadata alert is handled": "AlertType.METADATA_RECEIVED" in engine and "metadataReady()" in engine,
    "metadata resolution has a timeout": "METADATA_TIMEOUT_SECONDS" in engine and "Timed out resolving torrent metadata" in engine,
    "all files remain ignored until explicit selection": "handle.filePriority(i, Priority.IGNORE)" in engine and "selectVideoFile(int fileIndex)" in engine,
    "no implicit largest-file selection": "largest =" not in engine and "selected = -1" not in engine,
    "piece verification precedes disk reads": engine.index("if (handle.havePiece(piece))") < engine.index("channel.read(destination, position)"),
    "seek requests prioritize exact pieces": "handle.setPieceDeadline(piece, 0)" in engine,
    "piece waits are bounded": "PIECE_TIMEOUT_MILLIS" in engine,
    "VPN guard is mandatory and fail closed": "networkGuard == null" in engine and "return false;" in engine and "mVpnBlocked" in engine,
    "VPN loss pauses native transfer": "handle.pause()" in engine and "VPN protection was lost" in engine,
    "cancellation wakes blocked readers": "mReadLock.notifyAll()" in engine and "Torrent session was cancelled" in engine,
    "pre-player torrent flow follows Activity lifecycle": "LifecycleEventObserver" in flow and "Lifecycle.Event.ON_STOP" in flow and "Lifecycle.Event.ON_DESTROY" in flow,
    "flow closes torrent engine after player handoff": "Closing the flow must stop the" in flow and "if (mEngine != null)" in flow and "mEngine.close();" in flow,
    "P2P upload consent is explicit": "Agree and continue" in flow and "userAcceptedP2pSharing" in engine,
    "file picker requires a user choice": "Choose a video" in flow and ".setItems(labels" in flow,
    "torrent stream reaches existing Media3 player": "TvVideoPlayerDialog.showTorrent" in flow and "TvTorrentDataSource.Factory(mTorrentSource)" in player,
    "Media3 source delegates pause/resume": "PausableReader" in source and "pauseTorrentSource()" in player and "resumeTorrentSource()" in player,
    "no competing HTTP playback server in backend": "ServerSocket" not in engine and "HttpServer" not in engine,
    "no Proton implementation is committed in engine": "Proton" not in engine and "vpn-core-internal" not in engine,
    "Proton app integration uses the official package": 'PROTON_PACKAGE = "ch.protonvpn.android"' in proton,
    "Proton app can be launched by the integration": "getLaunchIntentForPackage(PROTON_PACKAGE)" in proton,
    "missing app links to Proton's Android TV download page": "https://protonvpn.com/download-androidtv" in proton,
    "VPN guard checks and pins the process default VPN network": "getActiveNetwork()" in proton and "TRANSPORT_VPN" in proton and "mConfirmedVpnNetwork" in proton and "confirmedVpn.equals(activeVpn)" in proton,
    "VPN guard fails closed until user confirms Proton": "mUserConfirmedProtonConnection" in proton and "return false;" in proton,
    "Proton flow requires explicit provider confirmation": "Proton is connected" in flow and "confirmProtonConnection()" in flow,
    "already-active VPN goes directly to Proton confirmation": "if (mProtonIntegration.isVpnNetworkActive())" in flow and "handleProtonReturn();" in flow,
    "VPN network replacement offers Proton reconfirmation": "Reconnect Proton VPN" in flow and "mEngine.resume()" in flow,
    "Proton flow provides app and system settings handoff": "openProtonVpn(mActivity)" in flow and "openAndroidVpnSettings(mActivity)" in flow,
    "TV magnet links enter the Proton-protected torrent flow": "TvTorrentFlow.open(activity, magnet.toCanonicalMagnetUri())" in external_nav and "TvMagnetUri.parse(originalUrl)" in external_nav and "params.hasUserGesture()" in external_nav and "params.isIncognito()" in external_nav,
    "TV address bar magnet input opens native torrent flow": 'text.regionMatches(true, 0, "magnet:"' in read("android/java/org/chromium/chrome/browser/tv/TvBrowserControls.java") and "TvTorrentFlow.open(mActivity, magnet.toCanonicalMagnetUri())" in read("android/java/org/chromium/chrome/browser/tv/TvBrowserControls.java"),
    "incognito address-bar input cannot start torrents": "magnetTab.isIncognito()" in read("android/java/org/chromium/chrome/browser/tv/TvBrowserControls.java"),
    "magnet handoff canonicalizes validated fields": "toCanonicalMagnetUri()" in read("android/java/org/chromium/chrome/browser/tv/TvMagnetUri.java"),
    "manifest declares Proton package visibility": 'android:name="ch.protonvpn.android"' in manifest,
    "no privileged secure-settings or device-owner bypass": "READ_SECURE_SETTINGS" not in proton and "DevicePolicyManager" not in proton,
    "DataSource maps Media3 positions to random access": "mSource.readAt(mPosition" in data_source,
}

failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(("PASS " if passed else "FAIL ") + name)
if failed:
    raise SystemExit(f"{len(failed)} torrent integration checks failed")
print(f"{len(checks)} Media3 torrent integration checks passed.")
