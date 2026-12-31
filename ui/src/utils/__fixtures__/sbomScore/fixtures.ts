// TEST-ONLY (reads files with fs): the SBOM score report fixtures, as the raw strings the
// backend returns. The six goldens are copied unchanged from rearm-cli
// internal/bomscore/testdata/golden/ at commit 9ead33a (branch 2026-10-sbom-score, merge 13f5368);
// two-profiles, skip-files and version-2 are written for these specs (design SCORE-6 4.1).
// self is rearm-cli internal/bomscore/testdata/golden/fda.self.cdx.json copied unchanged at
// e0ee130 (SCORE-59); it is not in GOLDENS, which pins the pre-SCORE-10 absence of `options`
// and `input.componentsSkipped` that this newer golden carries (design SCORE-61 ADR-5).
// crypto-assets is the report of a rearm built from rearm-cli branch 2026-12-cbom at 476f406 (FDA
// checker rule set 4, CBOM-27), run as `rearm bomutils score --format json --profile cisa-2026
// --profile fda-premarket --infile rebom-backend/test/fixtures/score/full.types.cdx.json` and copied
// unchanged (CBOM-29, CBOM-6 3.7); it is not in GOLDENS either.
import { readFileSync } from 'fs'
import { join } from 'path'

export const GOLDENS = ['cisa-2026.cdx', 'cisa-2026.spdx', 'fda.cdx', 'fda.spdx', 'ntia-2021.cdx', 'ntia-2021.spdx']

// From the ui/ root vitest runs in: under happy-dom, import.meta.url is not a file URL.
const DIR = join(process.cwd(), 'src/utils/__fixtures__/sbomScore')

/** The fixture `<name>.json`, as text. */
export function fixtureText (name: string): string {
    return readFileSync(join(DIR, `${name}.json`), 'utf8')
}
