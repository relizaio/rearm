import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'
import { FINDINGS_ORG_SCOPE_NOTE } from '@/constants/instanceMetrics'

/**
 * Wiring guard for the props the findings list of an instance or cluster adds to the shared findings
 * dialog and to the two analysis dialogs (TPF-325). The three are shared by every host of the list and
 * not mounted in tests, so this reads their sources (comments stripped). What the wiring draws is
 * covered by the manual checks; the column builder and the wrapper run in their own specs.
 */
function sfcOf (file: string) {
    const { descriptor } = parseSfc(readFileSync(fileURLToPath(new URL(file, import.meta.url)), 'utf8'))
    return {
        template: descriptor.template!.content.replace(/<!--[\s\S]*?-->/g, ''),
        script: (descriptor.scriptSetup?.content || '').replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '')
    }
}

/** The opening tag of the first `<name ...>` in a template, attributes included. */
function openingTag (template: string, name: string): string {
    return template.match(new RegExp(`<${name}\\b(?:[^>"']|"[^"]*"|'[^']*')*>`))?.[0] || ''
}

/** Every opening `<name ...>` tag in a template. */
function openingTags (template: string, name: string): string[] {
    return template.match(new RegExp(`<${name}\\b(?:[^>"']|"[^"]*"|'[^']*')*>`, 'g')) || []
}

/** The body of the defaults object a component passes to withDefaults. */
function defaultsBlock (script: string): string {
    return script.match(/withDefaults\(defineProps<Props>\(\),\s*\{([\s\S]*?)\n\}\)/)?.[1] || ''
}

const vulnerabilityModal = sfcOf('./VulnerabilityModal.vue')
const createDialog = sfcOf('./CreateVulnAnalysisModal.vue')
const viewDialog = sfcOf('./ViewVulnAnalysisModal.vue')

describe('the shared findings dialog takes the instance list props (TPF-325)', () => {
    it('T-3042 VulnerabilityModal declares the four props with defaults that keep every other host as it was', () => {
        const { script } = vulnerabilityModal
        expect(script).toMatch(/\n\s*refreshActionTitle\?: string\n/)
        expect(script).toMatch(/\n\s*sourceContext\?: FindingSourceContext\n/)
        expect(script).toMatch(/\n\s*notice\?: string\n/)
        expect(script).toMatch(/\n\s*analysisScopeNote\?: string\n/)
        const defaults = defaultsBlock(script)
        expect(defaults).toMatch(/\brefreshActionTitle: 'Refresh Analytics Metrics for Date'/)
        expect(defaults).toMatch(/\bsourceContext: undefined\b/)
        expect(defaults).toMatch(/\bnotice: ''/)
        expect(defaults).toMatch(/\banalysisScopeNote: ''/)
    })

    it('T-3042 VulnerabilityModal draws the notice only when set, titles the refresh icon by the prop and hands the context to the columns', () => {
        const { template, script } = vulnerabilityModal
        expect(openingTag(template, 'n-alert')).toContain('v-if="notice"')
        expect(template).toMatch(/<n-alert\b[^>]*>\{\{ notice \}\}<\/n-alert>/)
        expect(script).toMatch(/title: props\.refreshActionTitle,/)
        expect(script).not.toContain("title: 'Refresh Analytics Metrics for Date'")
        const columnsCall = script.match(/buildVulnerabilityColumns\(h,[\s\S]*?\n\}\)\)/)?.[0] || ''
        expect(columnsCall).toContain('sourceContext: () => props.sourceContext')
    })

    it('T-3042 VulnerabilityModal passes the scope note to both analysis dialogs', () => {
        const { template } = vulnerabilityModal
        expect(openingTag(template, 'create-vuln-analysis-modal')).toContain(':scope-note="analysisScopeNote"')
        expect(openingTag(template, 'view-vuln-analysis-modal')).toContain(':scope-note="analysisScopeNote"')
    })

    it.each([['CreateVulnAnalysisModal', createDialog], ['ViewVulnAnalysisModal', viewDialog]])(
        'T-3042 %s declares scopeNote with an empty default and draws it only when set', (_name, dialog) => {
            expect(dialog.script).toMatch(/\n\s*scopeNote\?: string\n/)
            expect(defaultsBlock(dialog.script)).toMatch(/\bscopeNote: ''/)
            const alerts = openingTags(dialog.template, 'n-alert').filter((tag) => tag.includes('data-testid="analysis-scope-note"'))
            expect(alerts).toHaveLength(1)
            expect(alerts[0]).toContain('v-if="scopeNote"')
            expect(dialog.template).toMatch(/data-testid="analysis-scope-note">\{\{ scopeNote \}\}<\/n-alert>/)
        })

    it('T-3042 ViewVulnAnalysisModal passes the note on to the create dialog it hosts', () => {
        expect(openingTag(viewDialog.template, 'create-vuln-analysis-modal')).toContain(':scope-note="scopeNote"')
    })

    it('T-3042 the note says the analysis reaches every release and every instance', () => {
        expect(FINDINGS_ORG_SCOPE_NOTE).toContain('every release')
        expect(FINDINGS_ORG_SCOPE_NOTE).toContain('every instance')
        expect(FINDINGS_ORG_SCOPE_NOTE).toMatch(/^Organization-wide:/)
    })
})
