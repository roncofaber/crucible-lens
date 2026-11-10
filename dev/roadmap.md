# API alignment roadmap

The current implementation targets the Crucible V3 contract. Endpoint details belong in [architecture](architecture.md), UI conventions in [style](style.md), and native deployment requirements in [platform parity](platform-parity.md).

## Implemented

- Server-ordered resource collections, lazy facet groups, creation/modification filters, contextual sibling sequences with cursor continuation, offline project snapshots, and permission-driven management actions.
- Signed multipart dataset uploads with bounded parallel transfers, checksums, idempotent initiation, and in-memory retry checkpoints. A retry queries completed parts before transferring the remainder; checkpoints do not survive process death.
- Browser OAuth authorization-code login with PKCE, secure token storage, serialized refresh rotation, revocation on logout, and API-key fallback.
- Account preferences and recent-resource history synchronization, including optimistic concurrency, server recording controls, and guards against stale account writes.
- Accessible lineage and association graphs with depth selection, cycle-safe grouping, and truncation feedback.
- Deletion-request status and impact previews, request creation for samples/datasets, and capability-gated review from resource, project, and account screens.
- Instrument ownership/maintenance filters and user/project membership management.

## Deployment prerequisites

Browser sign-in needs the dedicated public-client registration and verified HTTPS callback described in [platform parity](platform-parity.md#browser-sign-in-deployment). Staging OAuth discovery returned HTTP 200 on 2026-11-10 and advertises public-client PKCE, refresh, and revocation. The implementation is locally validated with mocked OAuth exchanges; live browser login, refresh, logout, and verified-link delivery require an enabled server and signed device builds.

OAuth token retention, server-backed preferences/history, and Android backup exclusions require a separate review of the published privacy policy before distribution. `PRIVACY.md` must only change with explicit approval.

## Deferred features

- Direct lab barcode printing needs a printer-selection workflow and clear handling of accepted, failed, and timed-out print jobs.
- Similar-resource discovery can use existing resource embeddings. Free-text semantic search additionally needs a supported text-to-embedding service contract; the vector search endpoint alone is insufficient.
- iOS distribution needs macOS/Xcode validation, signing, associated-domain deployment, and device testing. Kotlin compilation on Linux does not establish those properties.

## Validation

Run `./scripts/verify-change.sh` for Android compilation and common host tests. Run `./scripts/check-api-contract.sh` against staging, or pass a saved staging OpenAPI schema, `./gradlew :composeApp:compileKotlinIosSimulatorArm64` for iOS Kotlin, and `./gradlew :androidApp:assembleDebug` for an installable Android artifact. These checks do not mutate live scientific records.
