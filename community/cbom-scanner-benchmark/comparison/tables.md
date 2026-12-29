## Table 1. Backend (Java), product code, all tools on the same 1482 files

| Tool | Places found (of 77) | Uses named exactly (of 101) | Uses named by family only | Direct calls, exact + family (of 43) | All other uses (of 58) | Right, of reports that name an algorithm | Reports naming no algorithm | Right, of all product reports |
|---|---|---|---|---|---|---|---|---|
| oqs-scanner 2.2.1 | 34 (44%) | 33 (33%) | 1 | 28 + 1 | 5 | 48 of 320 (15%) | 1 | 48 of 321 (15%) |
| CryptoScan 1.5.0, name read from its matched text | 30 (39%) | 20 (20%) | 10 | 19 + 10 | 1 | 44 of 319 (14%) | 334 | 44 of 653 (7%) |
| CryptoScan 1.5.0 | 30 (39%) | 0 (0%) | 30 | 0 + 29 | 1 | 44 of 319 (14%) | 334 | 44 of 653 (7%) |
| pqaudit 0.6.0 | 26 (34%) | 26 (26%) | 0 | 25 + 0 | 1 | 51 of 417 (12%) | 0 | 51 of 417 (12%) |
| cdxgen 13.12.0 | 25 (32%) | 25 (25%) | 0 | 23 + 0 | 2 | 26 of 27 (96%) | 0 | 26 of 27 (96%) |
| dep-scan 7.0.0 | 24 (31%) | 24 (24%) | 0 | 23 + 0 | 1 | 25 of 29 (86%) | 0 | 25 of 29 (86%) |
| CBOMkit 3.0.0-beta.3 | 23 (30%) | 23 (23%) | 0 | 23 + 0 | 0 | 23 of 25 (92%) | 3 | 23 of 28 (82%) |
| qrp-mcp 0.62.0 | 10 (13%) | 10 (10%) | 0 | 9 + 0 | 1 | 18 of 62 (29%) | 0 | 18 of 62 (29%) |
| cdxgen 13.11.0 | 6 (8%) | 6 (6%) | 0 | 4 + 0 | 2 | 7 of 28 (25%) | 0 | 7 of 28 (25%) |


## Table 2. All three codebases, product code, tools that read Java, TypeScript and Go

| Tool | Places found (of 137) | Uses named exactly (of 186) | Uses named by family only | Direct calls, exact + family (of 85) | All other uses (of 101) | Right, of reports that name an algorithm | Reports naming no algorithm | Right, of all product reports |
|---|---|---|---|---|---|---|---|---|
| oqs-scanner 2.2.1 | 58 (42%) | 55 (30%) | 7 | 50 + 7 | 5 | 75 of 478 (16%) | 3 | 75 of 481 (16%) |
| CryptoScan 1.5.0 | 57 (42%) | 0 (0%) | 61 | 0 + 59 | 2 | 71 of 476 (15%) | 420 | 73 of 896 (8%) |
| CryptoScan 1.5.0, name read from its matched text | 56 (41%) | 42 (23%) | 18 | 41 + 17 | 2 | 70 of 476 (15%) | 420 | 72 of 896 (8%) |
| cdxgen 13.12.0 | 51 (37%) | 49 (26%) | 2 | 46 + 2 | 3 | 51 of 54 (94%) | 102 | 52 of 156 (33%) |
| dep-scan 7.0.0 | 50 (36%) | 48 (26%) | 2 | 46 + 2 | 2 | 50 of 56 (89%) | 102 | 51 of 158 (32%) |
| pqaudit 0.6.0 | 50 (36%) | 46 (25%) | 8 | 45 + 8 | 1 | 80 of 639 (13%) | 0 | 80 of 639 (13%) |
| cdxgen 13.11.0 | 32 (23%) | 30 (16%) | 2 | 27 + 2 | 3 | 32 of 55 (58%) | 102 | 33 of 157 (21%) |
| qrp-mcp 0.62.0 | 16 (12%) | 14 (8%) | 6 | 13 + 6 | 1 | 25 of 119 (21%) | 0 | 25 of 119 (21%) |


Notes: qrp-mcp says it does not report SHA-2, SHA-3, HMAC, symmetric ciphers or key derivation. Of the 49 uses it does cover it finds 10. (backend) qrp-mcp says it does not report SHA-2, SHA-3, HMAC, symmetric ciphers or key derivation. Of the 86 uses it does cover it finds 20. (all three)
oqs-scanner runs CryptoScan inside, and dep-scan runs cdxgen inside: these pairs are not independent results.

## Table 3. The same cleanup for every cdxgen-based tool: Go items that are only an identifier removed (named config, not a tool default)

| Tool | Places found (of 137) | Uses named exactly (of 186) | Uses named by family only | Direct calls, exact + family (of 85) | All other uses (of 101) | Right, of reports that name an algorithm | Reports naming no algorithm | Right, of all product reports |
|---|---|---|---|---|---|---|---|---|
| cdxgen 13.12.0 | 51 (37%) | 49 (26%) | 2 | 46 + 2 | 3 | 51 of 54 (94%) | 102 | 52 of 156 (33%) |
| cdxgen 13.12.0 + Go filter | 51 (37%) | 49 (26%) | 2 | 46 + 2 | 3 | 51 of 54 (94%) | 4 | 52 of 58 (90%) |
| cdxgen 13.11.0 | 32 (23%) | 30 (16%) | 2 | 27 + 2 | 3 | 32 of 55 (58%) | 102 | 33 of 157 (21%) |
| cdxgen 13.11.0 + Go filter | 32 (23%) | 30 (16%) | 2 | 27 + 2 | 3 | 32 of 55 (58%) | 4 | 33 of 59 (56%) |
| dep-scan 7.0.0 | 50 (36%) | 48 (26%) | 2 | 46 + 2 | 2 | 50 of 56 (89%) | 102 | 51 of 158 (32%) |
| dep-scan 7.0.0 + Go filter | 50 (36%) | 48 (26%) | 2 | 46 + 2 | 2 | 50 of 56 (89%) | 4 | 51 of 60 (85%) |


## Table 4. Direct calls per language, exact + family

| Tool | Java (of 43) | TypeScript (of 18) | Go (of 24) |
|---|---|---|---|
| cdxgen 13.12.0 | 23 + 0 | 11 + 1 | 12 + 1 |
| cdxgen 13.11.0 | 4 + 0 | 11 + 1 | 12 + 1 |
| dep-scan 7.0.0 | 23 + 0 | 11 + 1 | 12 + 1 |
| CBOMkit 3.0.0-beta.3 | 23 + 0 | not supported | not tested (licence) |
| CryptoScan 1.5.0 | 0 + 29 | 0 + 9 | 0 + 21 |
| oqs-scanner 2.2.1 | 28 + 1 | 9 + 0 | 13 + 6 |
| pqaudit 0.6.0 | 25 + 0 | 9 + 0 | 11 + 8 |
| qrp-mcp 0.62.0 | 9 + 0 | 1 + 0 | 3 + 6 |


## Table 5. Right, of reports that name an algorithm, per language

| Tool | Java | TypeScript | Go |
|---|---|---|---|
| cdxgen 13.12.0 | 26 of 27 (96%) | 12 of 13 (92%) | 13 of 14 (93%) |
| cdxgen 13.11.0 | 7 of 28 (25%) | 12 of 13 (92%) | 13 of 14 (93%) |
| dep-scan 7.0.0 | 25 of 29 (86%) | 12 of 13 (92%) | 13 of 14 (93%) |
| CBOMkit 3.0.0-beta.3 | 23 of 25 (92%) | not supported | not tested (licence) |
| CryptoScan 1.5.0 | 44 of 319 (14%) | 9 of 31 (29%) | 18 of 126 (14%) |
| oqs-scanner 2.2.1 | 48 of 320 (15%) | 9 of 31 (29%) | 18 of 127 (14%) |
| pqaudit 0.6.0 | 51 of 417 (12%) | 13 of 76 (17%) | 16 of 146 (11%) |
| qrp-mcp 0.62.0 | 18 of 62 (29%) | 1 of 4 (25%) | 6 of 53 (11%) |


## Table 6. What every product report was (CBOMkit: backend only)

| Tool | right | right general | hash inside listed | other algorithm here | no listed use here | nameless | certificate item | all |
|---|---|---|---|---|---|---|---|---|
| cdxgen 13.12.0 | 50 | 1 | 2 | 0 | 1 | 100 | 2 | 156 |
| cdxgen 13.11.0 | 31 | 1 | 3 | 19 | 1 | 100 | 2 | 157 |
| dep-scan 7.0.0 | 49 | 1 | 2 | 0 | 4 | 100 | 2 | 158 |
| CBOMkit 3.0.0-beta.3 | 23 | 0 | 2 | 0 | 0 | 3 | 0 | 28 |
| CryptoScan 1.5.0 | 0 | 71 | 3 | 1 | 401 | 6 | 414 | 896 |
| oqs-scanner 2.2.1 | 72 | 3 | 3 | 2 | 398 | 3 | 0 | 481 |
| pqaudit 0.6.0 | 76 | 4 | 7 | 4 | 548 | 0 | 0 | 639 |
| qrp-mcp 0.62.0 | 20 | 5 | 0 | 3 | 91 | 0 | 0 | 119 |


## Table 7. How much the choices matter, all three codebases: exact + family / right reports

| Tool | base | same line only | 10 lines | same file | one report counts for one use only |
|---|---|---|---|---|---|
| cdxgen 13.12.0 | 49+2 / 94% | 47+2 / 89% | 50+2 / 94% | 55+2 / 96% | 51 |
| cdxgen 13.11.0 | 30+2 / 58% | 28+2 / 53% | 31+2 / 58% | 37+2 / 64% | 32 |
| dep-scan 7.0.0 | 48+2 / 89% | 47+2 / 86% | 49+2 / 91% | 51+2 / 96% | 50 |
| CryptoScan 1.5.0 | 0+61 / 15% | 0+58 / 11% | 0+61 / 17% | 1+73 / 34% | 57 |
| oqs-scanner 2.2.1 | 55+7 / 16% | 50+7 / 11% | 55+7 / 18% | 60+13 / 31% | 58 |
| pqaudit 0.6.0 | 46+8 / 13% | 46+8 / 8% | 48+8 / 16% | 51+12 / 34% | 50 |
| qrp-mcp 0.62.0 | 14+6 / 21% | 14+6 / 13% | 14+6 / 27% | 19+3 / 54% | 15 |
| CryptoScan 1.5.0 (CycloneDX file) | 0+61 / 15% | 0+58 / 11% | 0+61 / 17% | 1+73 / 34% | 57 |
| oqs-scanner 2.2.1 (CycloneDX file) | 55+7 / 16% | 50+7 / 11% | 55+7 / 18% | 60+13 / 31% | 58 |
| qrp-mcp 0.62.0 (CycloneDX file) | 8+6 / 21% | 8+6 / 12% | 8+6 / 24% | 12+3 / 53% | 10 |


## Table 8. How much the choices matter, backend: exact + family / right reports

| Tool | base | same line only | 10 lines | same file | one report counts for one use only |
|---|---|---|---|---|---|
| cdxgen 13.12.0 | 25+0 / 96% | 23+0 / 85% | 26+0 / 96% | 31+0 / 100% | 25 |
| cdxgen 13.11.0 | 6+0 / 25% | 4+0 / 14% | 7+0 / 25% | 13+0 / 36% | 6 |
| dep-scan 7.0.0 | 24+0 / 86% | 23+0 / 79% | 25+0 / 90% | 27+0 / 100% | 24 |
| CBOMkit 3.0.0-beta.3 | 23+0 / 92% | 23+0 / 88% | 23+0 / 92% | 24+0 / 92% | 22 |
| CryptoScan 1.5.0 | 0+30 / 14% | 0+29 / 9% | 0+30 / 17% | 1+40 / 28% | 30 |
| oqs-scanner 2.2.1 | 33+1 / 15% | 28+1 / 9% | 33+1 / 18% | 36+7 / 28% | 34 |
| pqaudit 0.6.0 | 26+0 / 12% | 26+0 / 6% | 26+0 / 17% | 29+2 / 28% | 26 |
| qrp-mcp 0.62.0 | 10+0 / 29% | 10+0 / 15% | 10+0 / 37% | 11+0 / 60% | 9 |


## All tools together

75 of 186 uses (65 named exactly); 68 of 85 direct calls; 7 of 101 others.
