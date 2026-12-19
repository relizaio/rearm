import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Wiring guard for the last report line and the sender table of the instance view (TPF-301).
 * InstanceView is never mounted in tests, so this reads its source (comments stripped), the
 * instanceViewPostureWiring.spec.ts idiom; the behaviour runs in utils/instanceSenders.spec.ts.
 */
const source = readFileSync(fileURLToPath(new URL('./InstanceView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const template = descriptor.template!.content.replace(/<!--[\s\S]*?-->/g, '')

/** The element that starts at `marker` in the template, up to its first closing angle bracket. */
function openingTag (marker: string): string {
    const at = template.indexOf(marker)
    return at < 0 ? '' : template.slice(at, template.indexOf('>', at) + 1)
}

describe('InstanceView shows the last report and the senders with the shared helpers (TPF-301)', () => {
    it('imports the helpers and keeps no copy of the formatting', () => {
        const line = script.split('\n').find((l) => l.includes("from '@/utils/instanceSenders'")) || ''
        for (const name of ['LAST_REPORT_TOOLTIP', 'SENDER_TABLE_COLUMNS', 'lastReportText', 'relativeFromNow', 'senderRows']) {
            expect(line).toMatch(new RegExp(`\\b${name}\\b`))
        }
        expect(script).not.toMatch(/function relativeFromNow/)
        expect(script).not.toContain("'report received'")
        expect(script).not.toContain("'stored data'")
    })

    it('the header of the Deployed tab carries the line, from lastSeen, with the tooltip', () => {
        const header = template.slice(template.indexOf('Deployed Component Releases:'), template.indexOf('Unmatched Deployed Images:'))
        expect(header).toContain('{{ lastReportLine }}')
        expect(header).toContain('{{ LAST_REPORT_TOOLTIP }}')
        expect(header).toContain('title="Show Agent Data"')
        expect(script).toContain('lastReportText(updatedInstance.value?.lastSeen)')
    })

    it('the Agent Data dialog lists the senders above the editor, hidden when there are none', () => {
        const dialog = template.slice(template.indexOf('title="Instance Agent Data"'))
        const table = dialog.indexOf('<n-data-table')
        expect(table).toBeGreaterThan(-1)
        expect(table).toBeLessThan(dialog.indexOf('<prism-editor'))
        const tag = openingTag('<n-data-table\n                v-if="agentDataSenders.length"')
        expect(tag).toContain(':data="agentDataSenders"')
        expect(tag).toContain(':columns="agentDataSenderColumns"')
        expect(script).toContain('senderRows(updatedInstance.value?.senders)')
        expect(script).toMatch(/agentDataSenderColumns = SENDER_TABLE_COLUMNS\.map/)
    })

    it('a long sender id wraps in its own cell and never squeezes the date and basis cells', () => {
        // Measured in Chromium (TPF-301 round 2): without these rules one 256-character id
        // pushed the date over three to five lines and broke "report received" inside a word.
        const styles = descriptor.styles.map((st) => st.content).join('\n')
        expect(styles).toMatch(/\.agentDataSenders :deep\(td\.senderIdCell\)\s*\{[^}]*word-break:\s*break-all/)
        expect(styles).toMatch(/\.agentDataSenders :deep\(td\.senderFixedCell\),\s*\.agentDataSenders :deep\(th\.senderFixedCell\)\s*\{[^}]*white-space:\s*nowrap/)
        expect(script).toContain('className: c.className')
    })
})
