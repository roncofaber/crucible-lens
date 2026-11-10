<p align="center">
  <img src="app/src/commonMain/composeResources/drawable/crucible_text_light.png" alt="Crucible Lens" width="640">
</p>

Android + iOS app (Kotlin Multiplatform + Compose Multiplatform) for browsing, creating, and managing samples, datasets, and projects from the [Molecular Foundry](https://foundry.lbl.gov/)'s Crucible data system.

## Features

- QR code scanning and manual UUID lookup
- Search across samples, datasets, projects, and people, with scientific-metadata search, facet suggestions, creation and modification ranges, visibility filters, ownership filters, and missing-field filters
- Project browser with pinning, archiving, offline sync, combined assigned and shared resources, and member, join-request, or deletion-request management
- Create and edit samples, datasets, projects, and instruments; upload dataset files; add colleagues to a project from search or their profile
- Instrument browser with search, pinning, per-instrument dataset listing, and member or service-account operator management
- Resource collections with server ordering and facet groups that load on expansion, plus sibling navigation that retains the originating list and loads further pages
- Sample and dataset detail views with an interactive lineage graph sheet, access management, and deletion requests
- Dataset thumbnail viewing and editing plus scientific metadata viewing and editing
- Capability-gated service-account administration for authorized platform administrators
- Parent/child relationship navigation and Crucible Web integration
- QR code sharing for any resource
- Cross-device synchronization for pinned/archived projects, pinned/hidden instruments, and recent browsing history
- Light/dark theme with accent color and contrast picker, plus Android 12+ dynamic color
- Browser sign-in with PKCE on OAuth-enabled servers, with manual API-key sign-in as a fallback

## Requirements

- Android 8.0 (API 26) or higher
- Crucible account ([get yours here](https://crucible.lbl.gov/explore/))

## Installation

### For users

Crucible Lens is currently in **closed testing** on the Play Store.

1. Request access via email at [crucible-dev@lbl.gov](mailto:crucible-dev@lbl.gov) or on our [Discord](https://discord.gg/YapVkx7HhW) channel
2. Once added as a tester, opt in at the [testing link](https://play.google.com/apps/testing/gov.lbl.crucible)
3. Install/update from the [Play Store listing](https://play.google.com/store/apps/details?id=gov.lbl.crucible)
4. Launch the app > **Settings > Account** > **Sign in with browser**, or enter your API key if browser sign-in is unavailable

Every tagged version is also published on the [Releases](../../releases) page. If you prefer sideloading the APK, you can download it, allow "Install unknown apps" for your browser or file manager, and open the downloaded file to install it directly.

### For developers

1. Clone the repository
2. Open in Android Studio with support for AGP 9.x (see `gradle/libs.versions.toml` for the exact toolchain versions)
3. Let Gradle sync complete
4. Build the installable app with `:androidApp:assembleDebug` (see `AGENTS.md` for exact commands)
5. Run on a device or emulator (API 26+)
6. On first launch, go to **Settings > Account** and sign in with the browser or enter your API key

Browser sign-in requires a registered public client and verified callback links on the server. See [deployment requirements](dev/platform-parity.md#browser-sign-in-deployment). Staging is the reference for the upcoming API release; its discovery endpoint advertises public-client PKCE, refresh, and revocation. Use an API key on servers where browser sign-in is not configured.

iOS builds require Xcode on macOS - see `dev/platform-parity.md`.

## Tech Stack

Kotlin Multiplatform · Compose Multiplatform · Material 3 · Ktor · kotlinx.serialization · Koin · CameraX / ML Kit (QR scanning) · Coil

## Privacy

See the [privacy policy](https://roncofaber.github.io/crucible-lens/privacy/) ([source](PRIVACY.md)) for what data the app accesses and how it's used.

## License

[BSD-3-Clause](LICENSE).

Crucible Lens is an open-source project built by contributors to Crucible, published and maintained by [@roncofaber](https://github.com/roncofaber). It is not an official product of, and is not endorsed or supported by, the [Molecular Foundry](https://foundry.lbl.gov/), Lawrence Berkeley National Laboratory, the University of California, or the U.S. Department of Energy. "Crucible" and "Molecular Foundry" are used here only to identify the system this app connects to.
