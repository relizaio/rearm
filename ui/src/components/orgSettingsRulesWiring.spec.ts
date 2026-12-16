// FDAW-61 row 24 (REQ-13, ARCHITECTURE r3 3.3, F-2): the SBOM Rules tab of OrgSettings.vue. Every member may open it
// (in neither adminOnlyTabs nor proOnlyTabs, no v-if), it renders OverlayRulesPanel, and the panel's write fact is
// orgRulesWrite over OrgSettings' refs as declared (the unwrap lives in the tested helper, not here).
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

const SOURCE = readFileSync(fileURLToPath(new URL('./OrgSettings.vue', import.meta.url)), 'utf8')
const SCRIPT = SOURCE.slice(SOURCE.indexOf('<script'))
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').map(l => l.replace(/(^|[^:])\/\/.*$/, '$1')).join('\n')

function arrayOf (name: string): string[] {
    const m = SOURCE.match(new RegExp(`const ${name} = \\[([^\\]]*)\\]`))
    if (!m) throw new Error(`${name} not found`)
    return [...m[1].matchAll(/'([^']*)'/g)].map(x => x[1])
}

function pane (): string {
    const at = SOURCE.search(/<n-tab-pane[^>]*name="sbomRules"/)
    if (at < 0) return ''
    return SOURCE.slice(at, SOURCE.indexOf('</n-tab-pane>', at))
}

describe('OrgSettings.vue wires the SBOM Rules tab', () => {
    it('has the sbomRules pane labelled SBOM Rules, shown to every member', () => {
        const open = SOURCE.match(/<n-tab-pane[^>]*name="sbomRules"[^>]*>/)
        expect(open).not.toBeNull()
        expect(open![0]).toContain('tab="SBOM Rules"')
        expect(open![0]).not.toContain('v-if')
    })

    it('places it after Perspectives and before Admin Settings', () => {
        const at = SOURCE.indexOf('name="sbomRules"')
        expect(at).toBeGreaterThan(SOURCE.indexOf('name="perspectives"'))
        expect(at).toBeLessThan(SOURCE.indexOf('name="adminSettings"'))
    })

    it('renders OverlayRulesPanel with org-uuid and can-write-org', () => {
        const panel = pane().match(/<OverlayRulesPanel[^>]*\/>/)
        expect(panel).not.toBeNull()
        expect(panel![0]).toContain(':org-uuid="orgResolved"')
        expect(panel![0]).toContain(':can-write-org="canWriteOrgRules"')
        expect(SOURCE).toContain("import OverlayRulesPanel from './OverlayRulesPanel.vue'")
    })

    it('FDAW-22 3.6 item 7: passes the route query\'s rule prefill through rulePrefillFromQuery', () => {
        const panel = pane().match(/<OverlayRulesPanel[^>]*\/>/)
        expect(panel![0]).toContain(':prefill="rulePrefillFromQuery(route.query)"')
        expect(SOURCE).toContain("import { rulePrefillFromQuery } from '@/utils/supportGaps'")
    })

    it('lists sbomRules in neither adminOnlyTabs nor proOnlyTabs, and leaves adminOnlyTabs as it was', () => {
        expect(arrayOf('adminOnlyTabs')).not.toContain('sbomRules')
        expect(arrayOf('proOnlyTabs')).not.toContain('sbomRules')
        expect(arrayOf('adminOnlyTabs'))
            .toEqual(['integrations', 'audit', 'users', 'programmaticAccess', 'apiKeyGroups', 'freeFormKeys', 'adminSettings'])
    })

    it('computes the write fact with orgRulesWrite over the refs as declared', () => {
        expect(SCRIPT).toMatch(/const\s+canWriteOrgRules\s*:\s*ComputedRef<boolean>\s*=\s*orgRulesWrite\(\s*myUser\s*,\s*orgResolved\s*\)/)
        expect(SCRIPT).toMatch(/import\s*\{[^}]*\borgRulesWrite\b[^}]*\}\s*from\s*'@\/utils\/overlayRules'/)
        expect(SCRIPT).not.toMatch(/myUser\??\.permissions/)
        expect(SCRIPT.indexOf('orgRulesWrite(myUser')).toBeGreaterThan(SCRIPT.indexOf('const orgResolved'))
    })
})
