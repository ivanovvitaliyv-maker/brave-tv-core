# Adaptive VPN playback design

## Required playback behavior

This feature is a one-way, playback-first controller. It must not pause ExoPlayer, display a VPN dialog, or expose a VPN state transition in the player UI.

1. The user selects a video and the existing Media3 torrent path starts buffering.
2. Only after Media3 reports actual playback has started, sample the current VPN state.
3. If Brave TV's managed WireGuard tunnel is active, request tunnel shutdown while playback and the libtorrent session continue.
4. Sample the torrent engine's measured download rate once per second.
5. If three consecutive samples are below **50,000 bytes/second (50 KB/s)**, request WireGuard startup.
6. Keep the VPN enabled for the remainder of that playback session. Do not automatically switch it off again after throughput recovers.
7. Keep the same libtorrent session, torrent handle, Media3 source and playback position. Libtorrent should reconnect peers over the newly selected route; do not create a second torrent session.

The three-sample confirmation filters transient one-second dips. The threshold is decimal KB/s, not KiB/s.

## Current implementation status

- AdaptiveVpnPolicy implements the one-way state transitions without Android dependencies.
- AdaptiveVpnPolicyTest covers startup gating, VPN-off request, low-speed streak reset, the 50 KB/s trigger, one-shot connection request and session stop.
- The CI workflow compiles and runs the policy test.
- The policy is not yet wired to TvVideoPlayerDialog, JlibtorrentTorrentEngine, or a production WireGuard controller.
- The existing Proton-app handoff in the parent branch is legacy behavior and must be removed when the managed controller is integrated.

## VPN engine integration

The source tree already declares the WireGuard Android tunnel AAR (com_wireguard_android_java) in Chromium's Android dependencies. The intended provider-neutral adapter uses WireGuard's supported GoBackend and Android VpnService; it must not automate or inspect another VPN app's private APIs.

A one-time setup is unavoidable:
- The user must supply a valid WireGuard .conf profile from a provider that permits P2P traffic.
- Android requires the system VPN authorization prompt the first time Brave TV takes ownership of the VPN slot.
- The profile contains private key material and must be stored encrypted with an Android Keystore-backed key. Never log the profile, keys, endpoint credentials, or raw configuration.

Once provisioned and authorized, the controller can bring its own tunnel up/down in the background without per-playback confirmation.

## Provider compatibility is a release gate

A free plan is not automatically suitable for this architecture:
- Proton VPN Free allows manual WireGuard configuration, but Proton documents P2P servers as a paid feature. A Proton Free profile must not be presented as a verified torrent VPN.
- PrivadoVPN Free allows P2P according to independent testing and offers WireGuard in its app, but its own support says manual WireGuard configuration generation is Premium-only. The free app cannot be silently controlled by Brave TV through public Android APIs.
- hide.me Free supports WireGuard through its own app, but static WireGuard configuration is Premium-only.

Therefore, the controller can support provider-neutral WireGuard profiles, but the project must not claim a fully free, provider-compatible automated VPN until a provider confirms both P2P permission and a supported profile/API path. Do not scrape provider apps, reuse private APIs, or ship public/shared VPN credentials.

## Network and playback correctness

- VPN route changes can invalidate existing peer sockets. Keep the libtorrent session alive and verify automatic peer reconnection; do not pause the engine just because the default network changes.
- The torrent engine must no longer require a VPN-active guard for every read, because the required direct-network phase intentionally runs with VPN off. The managed controller owns the switch decision.
- Record download rate from libtorrent status, not from Media3's buffer growth alone. Media3 buffer health can be used as a secondary diagnostic, but the specified trigger is torrent download throughput.
- If the VPN startup fails, do not stop or pause the video solely to show a warning. Keep playback behavior intact and record a non-sensitive diagnostic. Do not falsely report that traffic is protected.
- The VPN controller must expose actual tunnel state and transition failures to the policy so it cannot assume a requested transition succeeded.
- Validate IPv4 and IPv6 routes, DNS routing, app process routing, reconnect behavior, and leak behavior on a real Android TV device.
- No VPN switch may call ExoPlayer pause/stop, recreate the Media3 source, or reset the playback position.

## Verification still required

1. Unit-test the policy and controller state machine, including slow startup, transient dips, tunnel startup failure and repeated network changes.
2. Run Android SDK 36 compilation and full Chromium GN/Ninja APK build.
3. On Android TV, measure peer reconnect time and confirm playback remains active through both tunnel transitions.
4. Capture packet routes before, during and after both transitions; verify the VPN is actually carrying torrent traffic when enabled.
5. Confirm the selected provider's free/paid plan terms allow the intended P2P use and that its WireGuard profile remains valid for automated reconnection.
