#!/usr/bin/env bash
set -euo pipefail

source_value="${1:-https://staging.crucible.lbl.gov/api/v4/openapi.json}"
contract_file="$source_value"
temporary_file=""

if [[ "$source_value" == http://* || "$source_value" == https://* ]]; then
    temporary_file="$(mktemp)"
    trap 'rm -f "$temporary_file"' EXIT
    curl -fsS "$source_value" -o "$temporary_file"
    contract_file="$temporary_file"
fi

jq -e '
    (.info.version | test("^4\\.")) and
    ([.paths["/samples"].get, .paths["/datasets"].get, .paths["/samples/facets"].get, .paths["/datasets/facets"].get] |
        all(.parameters | any(.name == "owner_ref" and ((.deprecated // false) == false))) and
        all(.parameters | any(.name == "owner_is_null"))) and
    (.components.schemas.TransferOwnershipRequest.properties.new_owner_ref != null) and
    (.components.schemas.ProjectCreate.properties.owner_ref != null) and
    (.components.schemas.ProjectWithLead.properties.owner != null) and
    ([.components.schemas.SampleResponse, .components.schemas.DatasetResponse, .components.schemas.InstrumentResponse] |
        all(.properties.owner != null)) and
    ([.components.schemas.SampleResponse, .components.schemas.DatasetResponse] | all(.properties.project != null)) and
    (.components.schemas.DatasetResponse.properties.instrument != null) and
    (.components.schemas.TransferOwnershipRead.properties.resource_mfid != null) and
    (.components.schemas.DeletionRequestRead.properties.resource_mfid != null) and
    (.components.schemas.AssociatedFileRead.properties.store_id != null) and
    (.components.schemas.AccessPrincipalType.enum | contains(["instrument_members"])) and
    (.paths["/users"].get.parameters | any(.name == "unique_id" and (.schema.anyOf | any(.type == "array")))) and
    (.paths["/instruments/{instrument_ref}/users/{user_ref}"].post != null) and
    (.paths["/samples"].get.parameters | any(.name == "anchor_mfid")) and
    (.paths["/datasets"].get.parameters | any(.name == "anchor_mfid")) and
    ([.paths["/samples"].get, .paths["/datasets"].get, .paths["/samples/facets"].get, .paths["/datasets/facets"].get] |
        all(.parameters | any(.name == "modification_time_gte")) and
        all(.parameters | any(.name == "modification_time_lte")) and
        all(.parameters | any(.name == "cursor"))) and
    (.components.schemas.ResourceSort.enum | contains(["name", "created", "updated"])) and
    (.components.schemas.FacetSort.enum | contains(["label", "count"])) and
    (.components.schemas.FacetResponse.properties.next_cursor != null) and
    (.components.schemas.FacetBucket.properties.value.anyOf | any(.type == "null")) and
    (.paths["/.well-known/oauth-authorization-server"].get != null) and
    (.paths["/users/search"].get.parameters | any(.name == "is_service_account")) and
    (.paths["/samples/facets"].get != null) and
    (.paths["/datasets/facets"].get != null) and
    ((.paths["/datasets/{dsid}/instrument"].put // .paths["/datasets/{dataset_mfid}/instrument"].put) != null) and
    ((.paths["/datasets/{dsid}/thumbnails/{thumbnail_id}"].patch // .paths["/datasets/{dataset_mfid}/thumbnails/{thumbnail_id}"].patch) != null) and
    (.paths["/service_accounts"].get != null) and
    (.paths["/service_accounts"].post != null) and
    ((.paths["/service_accounts/{unique_id}"].patch // .paths["/service_accounts/{service_account_ref}"].patch) != null) and
    ((.paths["/service_accounts/{unique_id}/rotate_key"].post // .paths["/service_accounts/{service_account_ref}/rotate_key"].post) != null) and
    (.components.schemas.AccountCapabilities.properties.can_manage_service_accounts != null) and
    (.components.schemas.ReadinessResponse.properties.database != null) and
    (.components.schemas.ResourceGraphResponse.properties.requested_depth != null) and
    (.components.schemas.ResourceGraphResponse.properties.returned_depth != null) and
    (.components.schemas.AssociationGraphEdge.properties.kind.const == "association") and
    (.paths["/account/preferences"].patch != null) and
    (.paths["/account/recent-resources"].get != null) and
    (.components.schemas.MultipartStatus.properties.upload_protocol.const == "xml-multipart-signed-v1")
' "$contract_file" >/dev/null

echo "Crucible API contract is compatible"
