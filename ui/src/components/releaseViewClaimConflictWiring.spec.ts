import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * FDAW-161 test 15, the seam: the single form shows the claim warning and Save does not read it; the bulk dialog's
 * Review selection reads bulkErrors, which validateBulkInput fills with the pair's refusal (supportClaimConflict.spec).
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const code = source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/<!--[\s\S]*?-->/g, '')
    .split('\n')
    .map(l => l.replace(/(^|[^:])\/\/.*$/, '$1'))
    .join('\n')

describe('the support claim conflict is wired into ReleaseView', () => {
    it('imports the warning text', () => {
        expect(source).toMatch(/import\s+\{[^}]*\bSUPPORT_CLAIM_CONFLICT_WARNING\b[^}]*\}\s+from\s+'@\/utils\/supportAttestationInput'/)
    })

    it('shows the warning alert while the form contradicts', () => {
        const alert = code.match(/<n-alert v-if="attestForm\.claimConflict\(\)" type="warning"[\s\S]*?<\/n-alert>/)
        expect(alert, 'the warning alert').not.toBeNull()
        expect(alert![0]).toContain('data-testid="attest-claim-conflict"')
        expect(alert![0]).toContain('{{ SUPPORT_CLAIM_CONFLICT_WARNING }}')
    })

    it('Save stays enabled: its disabled binding does not read the conflict', () => {
        const save = code.match(/:disabled="[^"]*!attestForm\.canSubmit\(\)"/)
        expect(save, 'the Save button binding').not.toBeNull()
        expect(save![0]).not.toContain('claimConflict')
    })

    // FDAW-171 T-13: Review is enabled on an invalid form so the errors can show (D-6); it sets the flag and stops
    // on bulkErrors, the confirm button stays disabled by them, and the refusal still reaches the alert.
    it('Review selection stops on bulkErrors, which carries validateBulkInput; confirm stays disabled by them', () => {
        const start = code.search(/\nasync function collectBulkTargets \(/)
        expect(start).toBeGreaterThan(0)
        const body = code.slice(start, start + code.slice(start + 1).search(/\n(async )?function /) + 1)
        const flag = body.indexOf('bulkAttempted.value = true')
        const stop = body.indexOf('if (bulkErrors.value.length) return')
        expect(flag).toBeGreaterThan(0)
        expect(stop).toBeGreaterThan(flag)
        expect(code).toMatch(/:disabled="bulk\.submitting\.value \|\| bulkErrors\.length > 0/)
        expect(code).toMatch(/const bulkErrors[^=]*= computed\(\s*\(\): string\[\] => \[[^\]]*validateBulkInput\(bulkForm\)\]\)/)
        expect(code).toMatch(/<template v-if="bulkAttempted">\s*<n-alert v-for="e in bulkErrors"/)
    })
})
