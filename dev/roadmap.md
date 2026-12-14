# API alignment roadmap

The current implementation targets the Crucible API 4 contract (`/api/v4`, checked against 4.3.2 and 4.4.0) and reads no deprecated fields or endpoints. Endpoint details belong in [architecture](architecture.md), UI conventions in [style](style.md), and native deployment requirements in [platform parity](platform-parity.md).

## Implemented

- Server-ordered resource collections, lazy facet groups, creation/modification filters, contextual sibling sequences with cursor continuation, offline project snapshots, and permission-driven management actions.
- Signed multipart dataset uploads with bounded parallel transfers, checksums, idempotent initiation, and in-memory retry checkpoints. A retry queries completed parts before transferring the remainder; checkpoints do not survive process death.
- Browser OAuth authorization-code login with PKCE, an Android Auth Tab, secure token storage, serialized refresh rotation, step-up sign-in for recent-authentication routes, and revocation on logout; API keys are not accepted.
- Account preferences and recent-resource history synchronization, including optimistic concurrency, server recording controls, and guards against stale account writes.
- Accessible lineage and association graphs with depth selection, cycle-safe grouping, and truncation feedback.
- Deletion-request status and impact previews, request creation for samples/datasets, and capability-gated review from resource, project, and account screens.
- Instrument ownership/maintenance filters and user/project membership management.

## Deployment prerequisites

Browser sign-in needs the dedicated public-client registration and verified HTTPS callback described in [platform parity](platform-parity.md#browser-sign-in-deployment). Production and staging OAuth discovery at `/api/v4` returned HTTP 200 on 2026-12-14. Production accepts the `crucible-lens` client; staging answered 400 for it, so the client or its callback is not registered there. The implementation is locally validated with mocked OAuth exchanges; live browser login, refresh, logout, and verified-link delivery require an enabled server and signed device builds.

OAuth token retention, server-backed preferences/history, and Android backup exclusions require a separate review of the published privacy policy before distribution. `PRIVACY.md` must only change with explicit approval.

## Deferred features

- Direct lab barcode printing needs a printer-selection workflow and clear handling of accepted, failed, and timed-out print jobs.
- Similar-resource discovery can use existing resource embeddings. Free-text semantic search additionally needs a supported text-to-embedding service contract; the vector search endpoint alone is insufficient.
- iOS distribution needs macOS/Xcode validation, signing, associated-domain deployment, and device testing. Kotlin compilation on Linux does not establish those properties.

## Validation

Run `./scripts/verify-change.sh` for Android compilation and common host tests. Run `./scripts/check-api-contract.sh` against staging, or pass a saved staging OpenAPI schema, `./gradlew :composeApp:compileKotlinIosSimulatorArm64` for iOS Kotlin, and `./gradlew :androidApp:assembleDebug` for an installable Android artifact. These checks do not mutate live scientific records.
