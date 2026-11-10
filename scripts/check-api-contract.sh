#!/usr/bin/env bash
set -euo pipefail

source_value="${1:-https://crucible.lbl.gov/testapi-staging/openapi.json}"
contract_file="$source_value"
temporary_file=""

if [[ "$source_value" == http://* || "$source_value" == https://* ]]; then
    temporary_file="$(mktemp)"
    trap 'rm -f "$temporary_file"' EXIT
    curl -fsS "$source_value" -o "$temporary_file"
    contract_file="$temporary_file"
fi

jq -e '
    (.info.version | test("^3\\.")) and
    (.paths["/samples"].get.parameters | any(.name == "owner_id" and ((.deprecated // false) == false))) and
    ((.paths["/samples"].get.parameters | any(.name == "owner_orcid")) == false or (.paths["/samples"].get.parameters | any(.name == "owner_orcid" and .deprecated == true))) and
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
