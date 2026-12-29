// The documentation of how TEA is turned on and off: it names the choices in the words of the screen, stands where a reader
// of ReARM CE finds it, and never says that a TEA id alone serves an organization. The labels are read from the constants,
// so a changed label changes the page with it.
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import { TEA_CE_SERVING_LABELS, TEA_SERVING_LABELS } from './teaProfile'

const doc = (f: string): string => readFileSync(resolve(__dirname, '../../../documentation_site/docs', f), 'utf8')
const page = doc('tea/index.md')
const tutorial = doc('tutorials/publish-over-tea.md')
const accessPage = doc('configure/programmatic-access.md')

const HEADING = '\n### Serving modes\n'
const bold = (label: string) => '**' + label + '**'

describe('TEA page: serving modes', () => {
    const section = page.split(HEADING)[1]?.split('\n### ')[0] ?? ''

    it('stands once, before the ReARM Pro section on custom domains', () => {
        expect(page.split(HEADING)).toHaveLength(2)
        expect(page.indexOf(HEADING)).toBeLessThan(page.indexOf('\n## Custom domains'))
    })

    it('names every choice of both editions in the words of the screen, and the default', () => {
        for (const label of [...Object.values(TEA_CE_SERVING_LABELS), ...Object.values(TEA_SERVING_LABELS)]) {
            expect(section, label).toContain(bold(label))
        }
        expect(section).toContain('| ' + bold(TEA_CE_SERVING_LABELS.NONE) + ' (the default) |')
        expect(section).toContain('an upgrade never turns serving on')
        expect(section).toContain('releases published earlier included')
    })

    it('says how to stop serving, and what is kept', () => {
        expect(section).toContain('To stop serving, choose ' + bold(TEA_CE_SERVING_LABELS.NONE))
        expect(section).toContain('are kept')
    })

    it('the table of editions gives each edition its own choices', () => {
        const row = page.split('\n').find(l => l.startsWith('| [Serving modes](#serving-modes) |'))!
        const [, , pro, ce] = row.split('|')
        for (const label of Object.values(TEA_SERVING_LABELS)) expect(pro, label).toContain(bold(label))
        for (const label of Object.values(TEA_CE_SERVING_LABELS)) expect(ce, label).toContain(bold(label))
        expect(ce).not.toContain(TEA_SERVING_LABELS.DOMAIN)
        expect(ce).not.toContain(TEA_SERVING_LABELS.LEGACY_UUID)
    })

    it('no page says that CE has no serving modes, or that a TEA id alone serves an organization', () => {
        for (const p of [page, tutorial, accessPage]) {
            expect(p).not.toMatch(/no serving modes?|once it has a TEA id|once the TEA id exists/i)
        }
    })
})

describe('TEA tutorial: turning serving on and off', () => {
    it('has the step after Save and before the first request', () => {
        const step = tutorial.indexOf('choose ' + bold(TEA_CE_SERVING_LABELS.LEGACY_UUID) + ' in **Serving mode**')
        expect(step).toBeGreaterThan(tutorial.indexOf('Click **Save**'))
        expect(step).toBeLessThan(tutorial.indexOf('\n## 2. '))
        expect(tutorial.indexOf('curl ')).toBeGreaterThan(step)
    })

    it('says at the end how to stop', () => {
        expect(tutorial.split('\n## Congratulations!\n')[1]).toContain('set **Serving mode** back to ' + bold(TEA_CE_SERVING_LABELS.NONE))
    })
})
