# Platform Parity: Android vs iOS

All UI lives in `commonMain` and renders identically on both platforms. Platform differences are
isolated to:

- `app/src/androidMain/kotlin/crucible/lens/` - Android actuals
- `app/src/iosMain/kotlin/crucible/lens/` - iOS actuals
- `androidApp/` - thin Android shell (signing, ProGuard, manifest, entry point)
- `iosApp/` - Xcode project + Swift entry point

The iOS entry point is `iosMain/App.kt`, reached via `MainViewController.kt` → `ContentView.swift` →
`iOSApp.swift`.

---

## Fully shared (commonMain)

| Area | Notes |
|---|---|
| All UI screens | Same composables, layout, and Material 3 theme on both platforms |
| Navigation | Single `NavGraph.kt`; every route reachable on both |
| API client + caching | `CrucibleApiService`, `CrucibleRepository`, `ObservableCache`, and account-scoped persistent offline data for selected projects |
| QR scan + display | `easyqrscan` and `qr-kit` composables |
| Browser OAuth | Shared discovery, PKCE, callback validation, token refresh, and logout |
| Theme / colour schemes | Identical M3 theme, dark/light, accent colours |
| Preferences reactivity | Both expose `StateFlow`; account-specific values switch with the active account and use DataStore on Android or NSUserDefaults on iOS |
| App logo | Both render the real image resource (`crucible_text_dark`/`_light`) - no text fallback |
| Animations, `HorizontalPager`, `LazyColumnScrollbar` | Identical behaviour |
| Pull-to-refresh | `PullToRefreshBox`; the indicator overlays content rather than shifting it, matching M3 and iOS `UIRefreshControl`. Don't slide content via `distanceFraction` - it conflates the user gesture with the refresh animation and bounces |

---

## Platform differences

### Android-only

| Feature | Android | iOS |
|---|---|---|
| **Splash screen** | `androidx.core:core-splashscreen` | None - needs an Xcode launch screen |
| **Dynamic colour** | Android 12+ | Forced `false`. Not a bug - Appearance settings hides the toggle where `supportsDynamicColor()` is false, so no dead control |

### Same feature, different implementation

| Feature | Android | iOS |
|---|---|---|
| Preferences persistence | DataStore (reactive, file-backed) | NSUserDefaults via `multiplatform-settings` |
| OAuth token storage | AES-GCM ciphertext in DataStore with a key held by Android Keystore | Device-only Keychain item |
| Offline project storage | Atomic app-private JSON file | Atomic app-private Library file |
| Connectivity monitoring | `ConnectivityManager.NetworkCallback` | Network framework path updates through `NWPathMonitor` |
| Crucible and OAuth callback links | Verified App Links received by `MainActivity`; sign-in prefers an AndroidX Auth Tab result | Universal Links received by SwiftUI `onContinueUserActivity` and `onOpenURL` |
| Clipboard | `ClipboardManager` | `UIPasteboard` |
| External URL opening | `Intent.ACTION_VIEW` | `UIApplication.openURL` |
| Crucible Web browser opening | Explicit AndroidX Custom Tab browser | `UIApplication.openURL`; Universal Links opened by their originating app stay in the browser |
| Share sheet | `Intent.ACTION_SEND` via chooser | `UIActivityViewController` |
| Image picker | `ActivityResultContracts.TakePicture` (camera) + `GetContent` (gallery) | `UIImagePickerController` (camera) + `PHPickerViewController` (gallery) - no third-party library on either platform |
| Toasts | `Toast.makeText` | `showToast()` posts to `platform.ToastBus` (`MutableSharedFlow<String>`), rendered by `ui.common.ToastHost` in `NavGraph`'s root `BoxWithConstraints` |
| App version string | `AppBuildConfig.VERSION_NAME` (generated at build time) | `NSBundle.mainBundle`'s `CFBundleShortVersionString`, falling back to a hardcoded string only if that Info.plist key is missing |
| Camera permission | Explicit request with rationale and app-settings recovery | System-managed `UIImagePickerController` prompt |

---

## Native lifecycle and storage

iOS project replicas live in app-private Library storage, migrating older Caches copies when loaded. Image pickers and sharing present from the active controller; share sheets anchor their popover on iPad. Android camera and gallery callbacks retain the current caller, QR scanning releases camera resources on disposal, and connectivity initialization is idempotent.

Android backup and device-transfer rules exclude legacy credential preferences and WebView state alongside existing DataStore and project-cache exclusions.

## Known gaps on iOS

1. **Splash screen** - add via Xcode (`LaunchScreen.storyboard` or the `UILaunchScreen` Info.plist key).
2. **Browser sign-in is deferred.** iOS opens the sign-in page in Safari and relies on a Universal Link to return, but neither official host serves `apple-app-site-association`, so the callback never reaches the app. With API-key sign-in removed, iOS users cannot sign in until this is finished. To finish it: serve the association file on both hosts (see [iOS Universal Links](#ios-universal-links)), set `DEVELOPMENT_TEAM` and enable Associated Domains for `crucible.lens`, and replace `openSignInPage`'s `openUrl` actual with `ASWebAuthenticationSession` using `Callback.https(host:path:)` (iOS 17.4 or later); that callback needs the `webcredentials` associated-domain service for the host and its association file, and is reported not to work in the Simulator. Then run a sign-in and a "Sign in again" step-up on a device.

The app ships on Android only today, so this does not block the current distribution.

## Browser sign-in deployment

Lens uses public client ID `crucible-lens`. Its callback is `https://{host}/lens/oauth/callback` on the server's own host for `crucible.lbl.gov` and `staging.crucible.lbl.gov`, and the production callback for any other server, which must then register `https://crucible.lbl.gov/lens/oauth/callback`. The Android manifest and iOS entitlements claim the callback path on both official hosts. Current upstream crucible-api accepts HTTPS callbacks or loopback HTTP, rejecting custom URI schemes. Nano's loopback listener is suitable for desktop CLI use; mobile Lens follows RFC 8252 with verified HTTPS App Links and Universal Links. On Android, an AndroidX Auth Tab (androidx.browser 1.9 or later and a supporting browser) returns the callback after checking Digital Asset Links; other browsers fall back to a Custom Tab and the App Link. iOS sign-in is deferred (see [Known gaps on iOS](#known-gaps-on-ios)). No client secret belongs in the app.

Add this entry to the server's `CRUCIBLE_AUTH_CLIENTS` JSON array while preserving its other clients, with the callback on that server's host (staging uses `https://staging.crucible.lbl.gov/lens/oauth/callback`):

```json
{
  "key": "lens",
  "client_id": "crucible-lens",
  "display_name": "Crucible Lens",
  "type": "public",
  "redirect_uris": ["https://crucible.lbl.gov/lens/oauth/callback"]
}
```

The server must expose `{apiBase}/.well-known/oauth-authorization-server` with the configured issuer, authorization/token/revocation endpoints, S256, token authentication method `none`, and authorization-response issuer support. Configure the server's public URL and identity providers according to upstream [authentication operations](https://github.com/MolecularFoundryCrucible/crucible-api/blob/main/docs/sign_in_operations.md). Upstream rejects using `CRUCIBLE_AUTH_CLIENTS` alongside legacy `HUB_AUTH_ENABLED`; migrate existing Hub registration into the same client list when necessary.

The public-client contract was checked against crucible-api 4.3.2 and 4.4.0 and nano-crucible 4.0.1. On 2026-12-14, discovery returned HTTP 200 on both official hosts, and `/oauth/authorize` accepted `crucible-lens` on production with the production callback and on staging with the staging callback. Both hosts served `assetlinks.json` for `gov.lbl.crucible` and the callback page, and neither served `apple-app-site-association`. A live browser round trip still requires deployment verification.

### Android App Links

The application ID is `gov.lbl.crucible`. Serve `/.well-known/assetlinks.json` on each callback host without redirects, authorizing that package and the SHA-256 signing-certificate fingerprints for the intended distribution. Play App Signing and a locally signed build can have different certificates. The manifest includes the exact OAuth callback path alongside resource links. `MainActivity` uses Android's `singleTask` launch mode to return callbacks to the existing activity and its navigation state; it clears callback data from the retained intent after delivery. Verify installed-app link handling on a device for the certificate being tested.

### iOS Universal Links

The app declares `applinks:crucible.lbl.gov` and `applinks:staging.crucible.lbl.gov` in `iosApp/iosApp/CrucibleLens.entitlements`. Set `DEVELOPMENT_TEAM` in `iosApp/project.yml`, regenerate the Xcode project, and enable Associated Domains for the app identifier in the Apple Developer account.

Serve this JSON without redirects at `/.well-known/apple-app-site-association` on both hosts, replacing `<APPLE_TEAM_ID>` with the same team ID used for signing. The bundle identifier is `crucible.lens`.

```json
{
  "applinks": {
    "details": [
      {
        "appIDs": [
          "<APPLE_TEAM_ID>.crucible.lens"
        ],
        "components": [
          {
            "/": "/explore/*"
          },
          {
            "/": "/lens/oauth/callback"
          }
        ]
      }
    ]
  }
}
```

The shared parser accepts project links at `/explore/{projectUuid}` and resource links at `/explore/{projectUuid}/samples/{resourceUuid}` or `/explore/{projectUuid}/datasets/{resourceUuid}`. It requires HTTPS, the exact production host, and canonical UUIDs. Links remain pending through sign-in and are consumed after navigation.

OAuth callbacks are routed before resource links and require a live pending sign-in. If the app cannot open, the callback website should show a restart-sign-in message without echoing the code. Serve it with `Cache-Control: no-store` and `Referrer-Policy: no-referrer`; omit callback query strings from access logs, analytics, and redirects.

---

## Building for iOS

**Prerequisites**: macOS with Xcode 16+, Java 17+ on PATH for framework linking and a runnable app. Shared and iOS Kotlin can be checked with `:composeApp:compileKotlinIosSimulatorArm64` on this project's Linux toolchain; that does not validate Swift compilation, signing, Universal Links, or device behavior.

```bash
# 1. Build the debug XCFramework (all simulator + device slices)
#    Output: app/build/XCFrameworks/debug/ComposeApp.xcframework
./gradlew :composeApp:assembleComposeAppDebugXCFramework

# 2. Generate the Xcode project from iosApp/project.yml (XcodeGen)
xcodegen generate --spec iosApp/project.yml

# 3. Open the .xcodeproj and press ▶, or build the simulator binaries directly
./gradlew :composeApp:iosSimulatorArm64Binaries
```

The framework must be added to the Xcode target as **Embed & Sign** (Project settings → General →
Frameworks, Libraries, Embedded Content). `project.yml` handles this; only a hand-built project needs
it set manually.

### Pointing at a local API

In Settings → API, set the base URL to your Mac's LAN IP, or loopback - the simulator shares the
Mac's localhost:

```
http://192.168.x.x:7778/testapi/
http://127.0.0.1:7778/testapi/
```

### Gradle properties

Already set in `gradle.properties` to suppress iOS-on-Linux warnings:

```properties
kotlin.native.ignoreDisabledTargets=true
android.suppressUnsupportedCompileSdk=36
```

---

## Files that differ between platforms

**Android** (`app/src/androidMain/`)
- `MainActivity.kt` - Activity entry point, edge-to-edge setup, preference collection, splash screen, and App Link handling
- `data/cache/PersistentProjectCache.kt` - app-private JSON project cache implementation
- `data/network/ConnectivityObserver.kt` - `ConnectivityManager.NetworkCallback` implementation
- `data/preferences/PreferencesManager.kt` - DataStore implementation
- `data/preferences/AndroidSecureCredentialStore.kt` - Android Keystore-backed credential implementation
- `data/util/CryptoUtils.kt` - `MessageDigest` SHA-256 and `SecureRandom`
- `platform/ImagePicker.kt` - `ActivityResultContracts` camera and gallery implementation
- `platform/Platform.kt` - `PlatformContext` binding
- `platform/PlatformBase64.kt` - `android.util.Base64` implementation
- `platform/PlatformInfo.kt` - `AppLogo` and `AppBuildConfig.VERSION_NAME` read
- `platform/PlatformUtils.kt` - clipboard, Custom Tabs, share sheet, and toast implementation
- `platform/QRScannerPlatform.kt` - camera permission request and `ScannerWithPermissions` wrapper
- `ui/common/ShareCardGenerator.kt` - Android `Canvas` QR share-card renderer

**iOS** (`app/src/iosMain/`)
- `App.kt` - composable entry point (replaces the Activity)
- `MainViewController.kt` - bridges Compose to `UIViewController`
- `IosDeepLinkHandler.kt` - routes SwiftUI Universal Links to OAuth callbacks or `DeepLinks`
- `data/cache/PersistentProjectCache.kt` - app-private `Library/project_cache` implementation
- `data/network/ConnectivityObserver.kt` - `NWPathMonitor` implementation
- `data/preferences/IosAppPreferences.kt` - NSUserDefaults implementation
- `data/preferences/IosSecureCredentialStore.kt` - Keychain credential implementation
- `data/util/CryptoUtils.kt` - CommonCrypto `CC_SHA256` and Security `SecRandomCopyBytes`
- `platform/ImagePicker.kt` - `UIImagePickerController` and `PHPickerViewController` implementation
- `platform/Platform.kt` - `PlatformContext` binding
- `platform/PlatformBase64.kt` - `NSData` base64 implementation
- `platform/PlatformInfo.kt` - `AppLogo` (image resource) and `appVersionName()` (`NSBundle` read)
- `platform/PlatformUtils.kt` - `UIPasteboard`, `UIApplication.openURL`, `UIActivityViewController`, and `ToastBus` implementation
- `platform/QRScannerPlatform.kt` - system-managed camera permission wrapper
- `ui/common/ShareCardGenerator.kt` - CoreGraphics QR share-card renderer

## Collection browsing

Android and iOS share server ordering, cursor pagination, facet grouping, modification-time filters, and collection-aware sibling navigation. Only synchronized assigned project resources are persisted; grouped browser pages and navigation sequences remain in memory and are cleared on account/server/privilege changes.

Collection refresh and retry state, normalized facet caching, and lifecycle-aware suggestion loading are shared. Project/instrument filters, sort/group choices, filter drafts, and sheet visibility use Compose `rememberSaveable`; destination ViewModels retain loaded pages and expansion during push-and-pop navigation. Closed or inactive filter sheets cancel suggestion loads, and hidden browsers defer mutation-driven reloads until active. Account changes clear retained browser and suggestion content on both platforms. Host tests cover the extracted state transitions and repository requests; iOS Kotlin compilation does not replace navigation and background/foreground checks on an iOS device or simulator.
