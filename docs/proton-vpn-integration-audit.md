# Proton VPN integration audit (pre-implementation)

**Status:** research only; no Proton code, dependency, manifest permission, VPN service, or UI has been added.

## Executive decision

A fully integrated Proton VPN toggle is technically plausible, but implementation is **not yet cleared**. The most promising technical path is Proton's current `vpn-core-internal` artifact and its `ProtonVpnCore` connection API, not the older `vpn-sdk-internal` artifact. The current public source shows Proton itself using this API. However, the artifact is explicitly named *internal*, has GPL-3.0 licensing, and the integration contract is not documented as a stable third-party SDK.

The main unresolved gate is distribution licensing: this repository declares MPL-2.0, while Proton's Android app and VPN core artifacts declare GPL-3.0. MPL-2.0 Section 3.3 expressly permits certain larger works with GPLv3 as a secondary license, but only if the MPL-covered code is not marked incompatible and the combined distribution satisfies the dual-license/source obligations. A complete Chromium + Brave + Android dependency licence inventory is required before shipping a single combined APK. This is a legal review item, not a reason to assume integration is impossible.

## 1. Brave licence baseline

Repository evidence on `tv-development`:
- Root `LICENSE` is Mozilla Public License 2.0.
- `package.json` declares `"license": "MPL-2.0"`.
- The Android GN file `android/BUILD.gn` contains Brave-specific Android build targets and MPL-2.0 file headers.
- This repository is Brave Core build/customization source; Chromium is fetched as a separate project during initialization. The full Chromium source and its generated third-party licence inventory are not present in this repository snapshot.

MPL 2.0 Section 3.3 permits a Larger Work that combines MPL-covered software with GPLv3-covered software, if the MPL code is not "Incompatible With Secondary Licenses". The MPL-covered files must also be made available under GPLv3 as a secondary license, while retaining MPL notices and satisfying MPL source-distribution obligations. This does **not** mean we can ignore the licences of Chromium, Brave components, or any other bundled dependency.

Before shipping:
1. Check all MPL file headers for the Exhibit B "Incompatible With Secondary Licenses" notice.
2. Generate the complete Android APK SBOM/licence report from the exact Chromium + Brave source revision and build configuration.
3. Identify any components whose licences, distribution restrictions, trademarks, signing arrangements, or source-availability terms conflict with GPLv3 obligations.
4. Confirm the intended source offer, notices, attribution UI, and end-user distribution terms with qualified open-source counsel.
5. If any conflict remains, obtain written permission/licensing clarification from the relevant rights holder or do not ship the embedded GPL component.

References:
- MPL 2.0: https://www.mozilla.org/en-US/MPL/2.0/
- Mozilla MPL/GPL combination guidance: https://www.mozilla.org/en-US/MPL/2.0/combining-mpl-and-gpl/
- Proton Android app GPLv3 licence: https://github.com/ProtonVPN/android-app/blob/master/LICENSE

## 2. Proton SDK / core audit

### Current Proton implementation evidence

The current Proton Android app source (master, inspected for this audit) imports:
- `me.proton.vpn.core.api.ProtonVpnCore`
- `me.proton.vpn.core.api.ProtonVpnConnectionManager`
- `me.proton.vpn.core.api.Dependencies`

Its `VpnCoreModule.kt` constructs `ProtonVpnCore.create(appContext, logger, persistentCacheCipher = null)`, supplies notification and system-event dependencies, and exposes `sdk.connectionManager`. Its `ProTunBackend.kt` then creates tunnel configuration using the current Proton session ID, certificate repository, selected server/peers, and settings, calls `vpnCore.connectionManager.connect(config)`, observes connection state, and disconnects through the same manager.

The current Proton version catalog declares:
- `me.proton.vpn:vpn-core-internal`
- version `3.0.5-1.0.52` in the inspected Proton source snapshot.

Maven metadata identifies this family as GPL-3.0. It is an AAR with Rust/native VPN dependencies and Kotlin/AndroidX runtime dependencies. The source project also documents Android SDK, NDK, CMake and SWIG prerequisites.

### Older SDK artifact

Maven Central also lists `me.proton.vpn:vpn-sdk-internal:0.1.29-1.0.29`, described as a Proton VPN connection SDK. It is GPL-3.0 and named *internal*. It appears older than the current Proton app's `vpn-core-internal` dependency. Do not select it just because its name contains "SDK".

### Suitability verdict

- **Promising:** the current Proton app itself consumes a core API rather than requiring us to reimplement the tunnel protocol.
- **Not established:** third-party stability guarantees, semantic versioning/API compatibility, supported integration docs, TV-specific contract, redistribution guidance, or a supported minimal dependency surface.
- **Risk:** the public app source's connection manager is deeply coupled to Proton app infrastructure (account/session, server metadata, certificates, settings, permission delegate, notification factory, system events, network state, logging, and dependency injection). The core AAR alone does not provide a complete drop-in "connect fastest" feature.
- **Recommendation:** do not add either artifact yet. First ask Proton whether `vpn-core-internal` is intended and supported for embedding in a third-party browser, which APIs are stable, and whether a separate SDK licence or integration agreement is available. If no support commitment is available, plan for maintaining a pinned adapter against the Proton source and test every Proton update.

References:
- Proton Android source: https://github.com/ProtonVPN/android-app
- Proton app README/build instructions: https://github.com/ProtonVPN/android-app/blob/master/README.md
- Proton version catalog: https://github.com/ProtonVPN/android-app/blob/master/gradle/libs.versions.toml
- Proton `VpnCoreModule.kt`: https://github.com/ProtonVPN/android-app/blob/master/app/src/main/java/com/protonvpn/android/di/VpnCoreModule.kt
- Proton `ProTunBackend.kt`: https://github.com/ProtonVPN/android-app/blob/master/app/src/main/java/com/protonvpn/android/vpn/protun/ProTunBackend.kt
- Maven metadata for `vpn-core-internal`: https://central.sonatype.com/artifact/me.proton.vpn/vpn-core-internal
- Maven metadata for `vpn-sdk-internal`: https://central.sonatype.com/artifact/me.proton.vpn/vpn-sdk-internal

## 3. Authentication and fastest-server architecture

### Authentication is required

Proton's official Android TV setup guide says a Proton Account is required. TV sign-in supports QR-code/browser sign-in or an 8-digit verification code. The app retains the signed-in session for later use. The general Android app has a guest mode, but the official Android TV instructions do not document guest mode as an available TV connection path; do not assume it works on TV or expose it as a product promise.

Proton's own source reinforces this: `CurrentUser` resolves the active Proton account, VPN user, and session ID through Proton Core account/session managers. The current `ProTunBackend` obtains that session ID to build a tunnel configuration. A bare VPN core library cannot authenticate a user or grant access to Proton's servers by itself.

**Product implication:** a one-time QR/browser login followed by a simple on/off toggle is realistic. A no-account/no-login connection is not supported by the documented TV flow. Never embed credentials or bypass Proton authentication.

### Quick Connect

Proton's official Android documentation describes connecting to the fastest country/server available for the user's location. Proton app source has a `GetQuickConnectIntent` use case and server/connection-intent abstractions. Server selection is account/plan-aware and depends on Proton's current server catalogue, availability, and feature access. We should delegate server selection to Proton's own supported connection API rather than inventing a "closest" algorithm from IP geolocation or scraping server load.

### Android VPN consent and lifecycle

Android requires an app to call `VpnService.prepare()`; if consent has not already been granted, the system returns an intent that must be launched to request user approval. Only one app can hold the prepared VPN role at a time; granting another VPN revokes the previous app's authorization, and only one VPN connection can run at once. Android also requires the VPN service to be declared with `BIND_VPN_SERVICE` and the `android.net.VpnService` intent filter. The OS shows VPN status/notification UI during an active connection.

**Product implication:** first connect requires an Android system consent screen. Later connects can be one-button if the authorization remains valid. We must handle another VPN taking over, permission revocation, tunnel loss, device reboot, service lifecycle, foreground notification, and disconnect cleanly.

References:
- Proton Android TV setup/auth: https://protonvpn.com/support/android-tv
- Proton Android fastest-country / guest-mode guidance: https://protonvpn.com/support/best-android-vpn-app
- Proton Android TV download/login flow: https://protonvpn.com/download-androidtv
- Android VPN developer guide: https://developer.android.com/develop/connectivity/vpn
- Android `VpnService` reference: https://developer.android.com/reference/android/net/VpnService

## 4. Recommended integration shape (subject to the gates above)

Target UX:
- A single **Proton VPN** tile/toggle in Brave TV settings or quick controls.
- First use: launch QR/browser account authorization, then Android VPN consent.
- Later use: one toggle; show connecting / connected / reconnecting / disconnected / error and the selected country/server label.
- Default action: Proton-managed Quick Connect / fastest eligible server.
- No username/password field in Brave; no locally invented Proton authentication; credentials/session tokens handled by Proton's supported account stack.
- Never claim VPN protection until the tunnel reports connected. On loss, surface a clear disconnected state.
- Respect the system's single-active-VPN model and provide a clear explanation if another VPN takes over.

Potential architecture:
1. Thin Brave TV UI and preference/state adapter.
2. Isolated Kotlin integration module wrapping Proton's approved core API.
3. Proton account/session + server catalogue + certificates/connection intent flow, only if Proton confirms how third-party apps should obtain and maintain these.
4. Android VPN service/permission/foreground lifecycle wired according to Proton's supported implementation, not copied partially without its supporting infrastructure.

## 5. Go / no-go checklist

| Gate | Current result | Required before implementation |
|---|---|---|
| MPL-2.0 / GPL-3.0 path | Conditional, potentially compatible | Header scan, full APK SBOM, source/notice plan, legal review |
| Current Proton core artifact | Identified | Proton confirms third-party use/support and API contract |
| Older `vpn-sdk-internal` | Not recommended | Do not use unless Proton explicitly recommends it |
| Proton authentication | Account/session required for documented TV flow | Confirm embedded QR/device-code auth path and session lifecycle |
| Fastest server | Supported by Proton app/product | Confirm API path for account/plan-aware Quick Connect |
| Android VPN consent | Mandatory first time | TV remote-compatible consent handling and lifecycle tests |
| TV reliability | Not yet tested | Build, reconnect, reboot, VPN conflict, network-loss and leak tests |

## Decision

**Proceed with integration planning, not code integration.** The next safe step is a focused technical spike on a disposable branch after Proton confirms the supported core API and licence/distribution conditions are reviewed. Do not add a GPL dependency to the production Brave TV build, alter the app manifest, or implement an independent Proton authentication protocol before those confirmations.


## 6. Private, single-household use changes the immediate licence gate

The owner has clarified that the intended build is for personal use at home only: no APK publication, no online distribution, no app-store release, and no sharing with other users.

This materially changes the immediate GPL/MPL risk. The GNU GPL FAQ states that merely running a GPL-covered program and making copies without conveying them to others imposes no GPL conditions. Therefore, for a genuinely private local build that is not conveyed to anyone else, GPL source-offer and redistribution obligations are not the immediate blocker. This does **not** waive licence terms if a binary or modified source is later shared, uploaded, published, or otherwise conveyed. It also does not remove third-party notices or obligations arising from any separate distribution of the source tree.

Practical consequence for this project:
- We do not need to stop a private prototype solely because Proton's core is GPL-3.0 and Brave Core is MPL-2.0.
- We must keep any Proton-derived integration changes out of the existing public GitHub repository/branches while the intention is private-only. A public branch or pull request is itself a public conveyance of the code.
- The current audit PR is documentation-only and contains no Proton implementation code.
- Do not upload a private APK, private source patch, signing material, Proton credentials, or account/session data to GitHub or another public service.
- If the project later becomes distributable, pause and perform the full combined-work licensing and source-compliance review before sharing anything.

This is a practical reading of GPL obligations, not legal advice. References:
- GNU GPL FAQ, “No distribution requirements”: https://www.gnu.org/licenses/gpl-faq.html#NoDistributionRequirements
- GPLv3 text: https://www.gnu.org/licenses/gpl-3.0.html

## 7. Refined implementation findings from Proton source

The current Proton Android TV login is not just a generic OAuth deep link. Its `TvQrLoginViewModel`:
- calls Proton Core `AuthRepository.getSessionForks(sessionId = null)`;
- generates a QR code using Proton's TV account URL and TV client ID;
- polls the session-fork state;
- completes login through Proton Core's `CreateLoginSessionFromFork` and `PostLoginAccountSetup` use cases.

This confirms the correct approach is to reuse Proton's account/auth stack, not reproduce its login protocol with hand-written HTTP requests. It also shows why the VPN core AAR alone is insufficient: authentication, account setup, user/session state, VPN entitlement, and server catalogue are additional Proton Core/app layers.

The current Proton app's `GetQuickConnectIntent` returns the fastest default intent for free users; paid users may use their configured default connection or recent connection, with availability checks and fallback to a valid default. Its `ConnectIntent.Fastest` is Proton's own fastest-country/server abstraction. For our deliberately simple TV UI, we should request Proton's supported Quick Connect intent and leave entitlement-aware selection to Proton. Do not rank servers independently by geographic distance or scrape load percentages.

References:
- Proton TV QR sign-in implementation: https://github.com/ProtonVPN/android-app/blob/master/app/src/main/java/com/protonvpn/android/tv/login/TvQrLoginViewModel.kt
- Proton Quick Connect intent: https://github.com/ProtonVPN/android-app/blob/master/app/src/main/java/com/protonvpn/android/redesign/recents/usecases/GetQuickConnectIntent.kt
- Proton connection intent types: https://github.com/ProtonVPN/android-app/blob/master/app/src/main/java/com/protonvpn/android/redesign/vpn/ConnectIntent.kt
- Proton core construction: https://github.com/ProtonVPN/android-app/blob/master/app/src/main/java/com/protonvpn/android/di/VpnCoreModule.kt

## 8. Updated decision and execution boundary

**Private prototype is approved in principle.** Do not wait for public redistribution legal review to explore a personal build. However, the production integration still must not begin by adding only `vpn-core-internal`: first determine and pin the minimum compatible set of Proton Core account/auth/server dependencies, and inspect the complete actual Android build checkout (Brave Core overlay plus Chromium) for Gradle/manifest integration points. The Brave Core repository alone is not a complete Android application checkout, so no honest full Android build can be claimed from this repository snapshot alone.

Implementation must happen in a private local working copy or a private repository, not a branch/PR in this public repository. Keep the existing public audit PR documentation-only. If a private working environment is not available through the current tools, prepare the exact patch plan and request the private checkout rather than leaking GPL-derived code into the public repo.
