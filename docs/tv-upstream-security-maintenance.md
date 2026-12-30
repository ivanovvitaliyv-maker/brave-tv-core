# Brave TV upstream and security update process

## Purpose

Keep the Brave/Chromium engine on a supported, security-maintained stable line without mixing upstream rebases with Android TV product changes. This process is intentionally separate from TV UI, launcher, remote-input, and branding work.

## Baseline at the time this process was prepared

- Brave Core package version: `1.97.59`
- Chromium tag in `package.json`: `155.0.8059.85`
- Current stable Brave release checked: `1.101.68`
- Chromium version reported for that release: `159.0.8154.113`

Sources:
- https://brave.com/latest/
- https://github.com/brave/brave-browser/releases/tag/v1.101.68

The branch `upstream/v1.101.68-assessment` currently points to the same commit as `tv-development`. It is not evidence that the version bump, patch rebase, or build has been completed.

## Update cadence and intake

1. Review Brave stable Android release notes at least weekly.
2. Review Chromium security announcements and the Brave release notes for security fixes between checks.
3. Treat an upstream security fix as an intake item, not as proof that the TV build already contains the fix.
4. Record the Brave release tag, exact Chromium version, release date, security-relevant changes, and affected platform scope before changing source.
5. Prefer the latest suitable stable Brave release. Do not silently jump to Nightly or Beta for a production baseline.

## Isolation rules

- Start each upstream update from the current accepted `tv-development` commit.
- Use a dedicated branch named `upstream/<brave-version>-upgrade`.
- Do not combine Chromium version changes with TV UI/branding changes.
- Keep TV-specific modifications identifiable and reviewable when upstream files move or change.
- Never force-push or discard TV patches to make an upstream sync appear clean.
- Do not merge an upstream branch merely because its version strings were updated.

## Required upgrade sequence

Follow the Brave Core version-upgrade procedure in [chromium_version_upgrade.md](chromium_version_upgrade.md):

1. Confirm the Brave tag and its corresponding Chromium tag from official release metadata.
2. Update the Brave Core version and Chromium tag together, recording the source release.
3. Initialize/sync the exact upstream dependencies and apply the existing patch set.
4. Inventory every patch failure. Resolve each against the new upstream source; document patches removed because upstream superseded them.
5. Regenerate patches only after conflict resolution, then run patch application again from a clean state.
6. Regenerate Chromium-derived localization strings where required.
7. Review changed Android manifests, permissions, foreground-service declarations, SDK/API assumptions, and TV launcher resource merging.
8. Inspect security fixes relevant to Android and confirm the corresponding upstream commits are present in the selected tag.

## Brave TV acceptance gates

An upstream update is not ready to merge until all applicable gates pass:

- Full Brave Android build using the exact pinned source and intended release configuration.
- Build variants for ARM32, ARM64, and x86-64 where the upstream Android build supports them.
- TV resource validation: manifest merge, Leanback launcher entry, adaptive icons, banner, strings, and Android `aapt2` compilation.
- Host-side TV remote-input policy tests and Android instrumentation tests.
- D-pad/OK/Back behavior, focus visibility and recovery, pointer/scroll modes, dialogs, and navigation after rotation or activity recreation.
- Install and launch checks on Android 11+ TV hardware or representative emulators.
- 1080p and native 4K layout checks; HDR, audio output, and media playback checks on capable hardware.
- Regression review for tabs, bookmarks, history, private browsing, downloads, Shields, and core browsing.
- Dependency and security review with no unresolved critical/high findings introduced by the update.

The lightweight TV resource workflow is a source-level gate only. It does not replace a full Chromium/Brave Android build or device acceptance.

## Security response

For a security-relevant upstream release:

1. Record the advisory/CVE identifiers and Brave/Chromium release references.
2. Identify the first Brave stable tag containing the fix.
3. Prioritize a dedicated upstream update branch and run the complete patch/build/test sequence.
4. If the fix cannot be integrated promptly, document the exposure and mitigation decision; do not describe the old pin as current or patched.
5. Require a human review before merging. Scheduled checks may report new releases, but must never auto-bump or auto-merge production source.

## Current status

The TV development branch has a passing lightweight resource and remote-input validation workflow. The upstream update itself remains pending: the current pin is Brave Core `1.97.59` / Chromium `155.0.8059.85`, and the assessment branch has not yet performed a real version bump.

No APK build or release is implied by this document.
