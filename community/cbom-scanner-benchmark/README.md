# CBOM scanner benchmark on ReARM's own code

We listed every use of cryptography in the product code of three ReARM components, then checked which of them seven source-code scanners find.
**Together the scanners found 75 of 186 uses. No single tool found more than 62.**
Of the tools scored on all three components, 8% to 33% of a tool's reports matched a listed use. Our filter for Go variable names raised that share
for cdxgen 13.12.0 from 33% to 90%. CBOMkit, scored on Java only, had 82%.

**No person has checked the list.** AI analysts made it and checked it. Read the numbers as close, not exact.
If you find a mistake, or maintain one of the tools and see a wrong setting, please open an issue.

## Main findings
- Scanners see direct calls in our code (68 of 85 found by at least one tool) and little else (7 of the other 101: libraries, connections, other
  programs, settings).
- Of 28 uses of public-key algorithms that a quantum computer could break, the tools together found 14, all of them signatures. No tool reported the
  key exchange groups.
- Of 24 legacy uses (MD5, MD4, DES, SHA-1 and what is built on them), none was found. Not all of these are security uses.

## Files
| File | What it is |
|---|---|
| [tool-matrix.md](tool-matrix.md) | Every use, and which tool found it |
| [list/](list) | The 186 uses as TSV and as CycloneDX 1.6 CBOMs, and the [rules](list/RULES.md) |
| [comparison/](comparison) | All score tables, one line per use, one line per report |
| [normalised/](normalised) | Every tool's reports in one common format. `<tool>.tsv` gives the main scores; the variants are explained below |
| [scripts/](scripts) | The scoring code, and the cdxgen filter `golem-identifiers.jq` |

Variants in `normalised/`: `-filter` = after our filter for Go variable names; `-cdxfile` = the tool's CycloneDX file instead of its own report format;
`cryptoscan150-matched` = algorithm name read from the text CryptoScan matched. `name_table.tsv` shows how each reported name was read; it is for reference only.

The CBOMs in `list/` were made from the TSV files and pass the CycloneDX 1.6 JSON schema. `selftest.py` checks that both hold the same uses.

## What was compared
- Code: [rearm](https://github.com/relizaio/rearm/tree/ecf3997eb11c2f3d5ca5e460849787e6354d8d12) (`backend`, Java, and `rebom-backend`, TypeScript) and
  [rearm-cli](https://github.com/relizaio/rearm-cli/tree/75d7170214f70ef36cebefd0b036ca8e1a6f6cf8) (Go), at these commits.
- Every tool read the same copy, with tests, docs (all `*.md`, including 18 files the backend ships), `ci/` and `.github/` removed first. No tool needed an exclude setting.
- Tool outputs were scored as written. The only change is the filter, and its results have their own rows.

| Tool | Settings |
|---|---|
| cdxgen 13.12.0 and 13.11.0 | cbom mode, spec 1.6, Go plugins 4.7.2 / 4.6.0, `--no-ignore`, Maven dependencies available |
| dep-scan 7.0.0 | `--checks crypto --offline --cdxgen-args=--no-ignore` (runs cdxgen 13.12.0 inside) |
| CBOMkit 3.0.0-beta.3 | code scan (Java, after a build) and directory scan (all three; only the backend is scored) |
| CryptoScan 1.5.0 | `--no-config --include-quantum-safe` |
| oqs-scanner 2.2.1 | `--offline --no-config --include-tests --include-vendored`; 4 engines (runs CryptoScan inside) |
| pqaudit 0.6.0 | default file types, `--no-dedupe` |
| qrp-mcp 0.62.0 | `--no-config`; scored on its own JSON, which lists more than its CycloneDX file |

All were the latest release on 2026-12-29, except cdxgen 13.11.0 (older on purpose). CBOMkit 3.0.0-beta.3 is a pre-release; its stable 2.5.0 was not run.

## Run the scoring again
`python3 scripts/score.py` (Python 3, no packages) rebuilds `comparison/` from `list/` and `normalised/`
and prints the score tables. The files should not change.
`python3 scripts/selftest.py` scores our own CBOMs like a tool and should find all 186 uses (exit code 1 if not).
To filter a cdxgen CBOM: `jq -f scripts/golem-identifiers.jq cbom.json > filtered.json`.

## Limits
- One product and one set of rules. The rules were changed once after early scores were known. 6 uses in code that nothing calls were taken out after
  the scoring; no tool had found them.
- Differences of 1 to 3 uses between tools mean nothing.
- A report that matches no listed use is not always wrong. It can be a true mention, such as a constant, an import or a general certificate remark.
- CBOMkit was scored on Java only. It does not read TypeScript. Its Go analyzer was not run: as we read its licence, use by AI is excluded, and AI ran these tests.
- oqs-scanner ran without six optional engines. A full setup may find more.
- qrp-mcp does not aim to report SHA-2, SHA-3, HMAC, symmetric encryption or key derivation.
- The raw tool outputs are not here: they are large and quote source code.
- Key and credential values are out of scope.
- The status and note columns were set by AI from the code.
