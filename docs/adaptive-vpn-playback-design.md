# Playback-scoped VPN behavior

## Agreed product behavior

Use the user's existing **Proton VPN Free** installation for ordinary website browsing. Do not use paid Proton P2P servers, paid plans, or a replacement VPN provider.

For a torrent video:
1. The user selects a video.
2. As soon as the torrent video starts buffering, Brave TV requests VPN disconnection in the background.
3. Keep VPN disconnected throughout buffering, playback, and the associated torrent download. There is no 50 KB/s threshold and no VPN reconnection during playback, even if throughput becomes poor.
4. Keep the existing torrent engine/session, torrent handle, Media3 source and playback position. Do not pause playback, display a VPN dialog, or reset the stream because of the VPN transition.
5. When the video playback and its associated torrent download session have both fully ended, restore the VPN state that existed before buffering began.

The policy is session-scoped. It must not disconnect a VPN that was already off, and it must not enable a VPN that was off before the video session.

## Critical Android / Proton limitation

A normal Android application cannot silently turn another app's VPN connection on or off through public Android APIs. Android permits a VPN app to manage its own VpnService; Brave TV cannot invoke Proton's private internals or silently control the Proton app. The Android VPN consent flow is system-controlled.

Therefore, the policy class and tests only describe desired transitions. They do not prove Proton can be toggled automatically. Before claiming this behavior is implemented, investigate a Proton-supported public integration/API. If none exists, the product must either:
- require a one-time user action to disconnect/reconnect Proton around a video session, or
- use a Brave TV-managed VPN profile, which is not the selected Proton Free arrangement.

Do not use Accessibility-based UI automation, private Proton APIs, root-only commands, or device-owner assumptions to bypass Android's security model.

## Proton Free and torrent traffic

Proton Free does not provide the paid P2P server feature. This design deliberately keeps Proton disconnected during torrent activity, so torrent peers use the ordinary network route. Do not reconnect Proton during playback or attempt to route torrent traffic through Proton Free.

## Implementation and verification requirements

- Trigger the disconnect request at the first buffering event, not at the first rendered frame.
- Keep the VPN-off hold until both player playback and torrent download are finished/cancelled.
- Handle user stopping playback, errors, activity recreation, process death, and app restart without losing the previous VPN state.
- Measure torrent speed for diagnostics only; it must not trigger VPN reconnection.
- Never call ExoPlayer pause/stop or recreate the Media3 source because of a VPN transition.
- Add a provider adapter only if Proton documents a supported control interface.
- Test on a real Android TV device. Confirm Proton state, peer route, playback continuity, and restoration behavior.
