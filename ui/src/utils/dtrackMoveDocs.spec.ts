// The documentation page on moving to the internal Dependency-Track says what the screens and the script say. Labels
// are read from the code where a constant holds them, and otherwise looked up in the component that shows them.
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

import { LEAVE_INTERNAL_TEXT, USE_INTERNAL } from '@/utils/internalDtrack'
import { UNLISTED_CHOICE } from '@/utils/licensePolicy'

const ROOT = resolve(__dirname, '../../..')
const read = (f: string): string => readFileSync(resolve(ROOT, f), 'utf8')
const page = read('documentation_site/docs/integrations/dtrackMove.md')
const dtrack = read('documentation_site/docs/integrations/dtrack.md')
const script = read('documentation_site/docs/public/dtrack/dtrack_policies_to_rearm.py')
const readmes = ['deploy/docker-compose/README.md', 'deploy/helm/rearm-helm/README.md'].map(read)

/** The labels the page quotes that are written in a component or a utility, not exported. */
const LABELS: Record<string, string[]> = {
    'ui/src/components/OrgIntegrations.vue': ['Yes, use it', 'Use an external Dependency-Track instead', 'Synchronize D-Track Projects'],
    'ui/src/components/PackageExclusions.vue': ['Package exclusions'],
    'ui/src/components/LicensePolicyEditor.vue': ['Import from file', 'Add license by name', 'Yes, save', 'Licenses that are not on the list', 'Enforced'],
    'ui/src/components/ReleaseView.vue': ['Explain scan status', 'Recompute findings from current scan and KEV state (no re-scan)', 'Recomputed'],
    'ui/src/utils/artifactScanStatus.ts': ['Read from the present Dependency-Track', 'Blocking components', 'no package to scan', 'Last scanned', 'Scan incomplete'],
}

describe('the page on moving to the internal Dependency-Track', () => {
    it('quotes the labels as the screens show them', () => {
        expect(page).toContain('`' + USE_INTERNAL + '`')
        expect(page).toContain('`' + UNLISTED_CHOICE.FLAG + '`')
        for (const [file, labels] of Object.entries(LABELS)) {
            const source = read(file)
            for (const label of labels) {
                expect(source, `${file}: ${label}`).toContain(label)
                expect(page, label).toContain('`' + label + '`')
            }
        }
    })

    it('has fourteen steps in order', () => {
        const steps = [...page.matchAll(/^### (\d+)\. /gm)].map(m => Number(m[1]))
        expect(steps).toEqual(Array.from({ length: 14 }, (_, i) => i + 1))
    })

    it('has the private packages entered before the button is pressed', () => {
        const step = (n: number): string => page.split(`\n### ${n}. `)[1].split('\n### ')[0]
        for (const text of [page.split('\n## The steps')[0], step(1), step(10)]) {
            expect(text).toContain('`Package exclusions`')
            expect(text).toContain('](/integrations/dtrack#private-packages)')
        }
        expect(dtrack).toContain('\n### Private packages\n')
    })

    it('has a row for every reason the script can give', () => {
        const reasons = [...script.split('WHAT_TO_DO = {')[1].split('\n}')[0].matchAll(/^ {4}'([A-Z_]+)':/gm)].map(m => m[1])
        expect(reasons.length).toBeGreaterThan(12)
        const table = page.split('## What the script does with a policy')[1].split('\n## ')[0]
        for (const reason of reasons) expect(table, reason).toContain('`' + reason + '`')
        for (const outcome of ['TAKEN', 'PARTLY_TAKEN', 'NOT_TAKEN', 'NOT_DECIDED']) {
            expect(script, outcome).toContain(`'${outcome}'`)
            expect(page, outcome).toContain('`' + outcome + '`')
        }
    })

    it('says that nothing stops the old Dependency-Track and that the delete is not the move', () => {
        expect(page).toContain('ReARM never stops the old Dependency-Track and never changes it because of the move.')
        expect(page).toContain('Deleting the integration is not the move.')
        expect(LEAVE_INTERNAL_TEXT).toContain('takes the organization off the internal Dependency-Track')
    })

    it('leaves no page that says a delete or an assignment alone brings such an organization to the instance', () => {
        for (const text of [page, dtrack, ...readmes]) {
            expect(text).not.toMatch(/only once the external integration is deleted/)
            expect(text).not.toMatch(/uses that instance from then on/)
            expect(text).not.toMatch(/An organization cannot turn off scanning/)
        }
        for (const text of [dtrack, ...readmes]) expect(text).toContain('`' + USE_INTERNAL + '`')
        expect(dtrack).toContain('](/integrations/dtrackMove)')
    })
})
