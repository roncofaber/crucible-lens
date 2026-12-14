---
name: add-api-endpoint
description: Add or change a Crucible API endpoint, request or response model, pagination path, repository cache, or scientific metadata write. Use when touching data/api, data/repository, API serialization, or create and edit network flows.
---

# Add a Crucible API endpoint

## Service layer

Add the method in `data/api/CrucibleApiService.kt` and wrap it with `safeCall` so non-2xx responses become `ApiResult.Error` values. Encode every interpolated URL path segment with `.encodeURLPathPart()`. The shared client uses `expectSuccess = true`; do not bypass that behavior.

```kotlin
suspend fun getWidget(widgetId: String): ApiResult<Widget> = safeCall {
    client.get("$baseUrl/widgets/${widgetId.encodeURLPathPart()}").body()
}
```

Use the service's `authHeaders()` for API-key authorization and privilege mode. For browser sessions, `ApiClient` supplies the current Bearer access token through `OAuthSessionManager`; do not capture or persist access tokens in a service or ViewModel. Keep OAuth token/revocation traffic and signed upload traffic on their separate clients. Handle both `ApiResult.Success` and `ApiResult.Error` at call sites.

Choose pagination from the endpoint response:

| Response | Helper |
|---|---|
| Offset and limit list | `fetchAllPages` |
| Keyset cursor list (samples, datasets, projects, instruments, join/deletion requests) | `fetchAllPagesCursor` |
| Intentionally bounded search | Decode the paginated envelope and use `items`; no all-pages helper |

Interactive resource browsing uses `CollectionSpec` and `getCollectionPage` or `getCollectionFacets`, consuming one cursor page per action. Reserve all-pages helpers for synchronization and other workflows that explicitly need complete collections. Use staging (`https://staging.crucible.lbl.gov/api/v4/openapi.json`) as the release contract reference and run `./scripts/check-api-contract.sh`.

Keep fixed project/instrument scope separate from editable filters. Facet suggestions omit only their own selection and then reapply fixed scope; grouped views retain every filter. Preserve null buckets, exact wire values, and server ordering. The API has no measurement-date facet and does not support keyword, data type, or legacy instrument-name constraints on facets; use flat browsing for those filters. Sibling sequences retain collection queries and continuation cursors, with an inclusive `anchor_mfid` only for the initial window. Never combine an anchor and a cursor or locally re-sort a partial server page.

Use explicit `@SerialName` values for wire fields that must remain stable, including single-word names whose Kotlin property might later be renamed.

## Scientific metadata

Sample and dataset create/update DTOs do not accept `scientific_metadata`; the server silently drops it. Create and edit flows therefore make a structural request and a separate metadata request.

- Metadata `POST` and `PATCH` return `ApiResult<JsonObject>`, not `ApiResult<Unit>`.
- On create, use a plain metadata `POST`. Record the created resource's `uniqueId` after the structural `POST` succeeds so retrying a failed metadata write updates the existing resource instead of creating a duplicate.
- On edit, use `diffMetadataWrite` from `ui/common/MetadataEditor.kt`.
- If no key was deleted, `PATCH` only the changed top-level keys.
- If a key was deleted at any depth, `POST ?overwrite=true` with the complete object because `PATCH` merges nested objects and cannot express deletion.

## Repository and cache

Use `CrucibleRepository` for data that should be cached or observed by multiple consumers. Back it with `ObservableCache`, using `Unit` with `maxSize = 1` for a whole collection or an entity ID for per-entity data. Let `ObservableCache` own TTL and LRU behavior. Capture `captureCacheEpoch()` before starting any asynchronous network read or mutation in `CrucibleRepository` or `DataSyncManager`, and guard cache writes with `isCacheEpochCurrent(epoch)`.

Expose observation when screens must react to cache updates. Do not copy an observed repository object into long-lived Compose state.

Skip the repository for a one-shot mutation with nothing to cache. Existing join-request mutations intentionally call `apiClient.service` from their ViewModels; pending join-request counts remain in the repository because several screens consume them.

## Documentation and tests

- Update the endpoint and caching sections of `dev/architecture.md`.
- Add an `Unreleased` changelog entry only for a user-visible change.
- Add a common test for new deterministic branching, parsing, sorting, or cache logic. A direct Ktor wrapper without app logic does not require a unit test.

## Verify

```bash
./scripts/verify-change.sh
```
