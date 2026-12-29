# Drop golem "related-crypto-material" items that name no algorithm and whose
# name is a bare identifier (Go variable/const names such as secretName, keyID).
def golem_identifier:
  .type == "cryptographic-asset"
  and (.cryptoProperties.assetType // "") == "related-crypto-material"
  and ((.cryptoProperties.relatedCryptoMaterialProperties.algorithmRef // "") == "")
  and ((.name // "") | test("^[A-Za-z_][A-Za-z0-9_]*$"));
([.components[] | select(golem_identifier) | ."bom-ref"]) as $drop
| .components |= map(select(golem_identifier | not))
| .dependencies |= ((. // []) | map(select(.ref as $r | $drop | index($r) | not)))
