# Drop golem "related-crypto-material" items that name no algorithm and whose
# name is a bare identifier (Go variable/const names such as secretName, keyID),
# and every dependency reference to them.
# Usage: jq -f golem-identifiers.jq cbom.json > filtered.json
def golem_identifier:
  .type == "cryptographic-asset"
  and (.cryptoProperties.assetType // "") == "related-crypto-material"
  and ((.cryptoProperties.relatedCryptoMaterialProperties.algorithmRef // "") == "")
  and ((.name // "") | test("^[A-Za-z_][A-Za-z0-9_]*$"));
def kept($drop): map(select(. as $r | $drop | index($r) | not));
([(.components // [])[] | select(golem_identifier) | ."bom-ref"]) as $drop
| if .components then .components |= map(select(golem_identifier | not)) else . end
| if .dependencies then .dependencies |= map(
    select(.ref as $r | $drop | index($r) | not)
    | if .dependsOn then .dependsOn |= kept($drop) else . end
    | if .provides then .provides |= kept($drop) else . end)
  else . end
