// @vitest-environment happy-dom
//
// FDAW-365: the bulk sweep result line, the <n-alert> in ReleaseView.vue that holds `bulk-result-counts`, read from the
// file and mounted. Every sentence follows the previous one after exactly one space: no two sentences glued, no double
// space, for every subset of the trailing counts, on both halves, with the concurrent-write alert on and off.
// FDAW-377 r2's `bulk-result-skipped-attested` span is rendered when the markup has it, so this holds in either land order.
import { describe, expect, it } from 'vitest'
import { defineComponent, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { readFileSync } from 'fs'
import { resolve } from 'path'
import { parse as parseSfc } from '@vue/compiler-sfc'
import { findElements } from '@/utils/__fixtures__/bulkFooter'

/** The result `<n-alert>` that holds `bulk-result-counts`, as written in the file. Throws unless exactly one. */
function resultAlertMarkup (): string {
    const source = readFileSync(resolve(__dirname, 'ReleaseView.vue'), 'utf8')
    const ast: any = parseSfc(source).descriptor.template?.ast
    const found = findElements(ast, (n: any) => n.tag === 'n-alert'
        && n.loc.source.includes('data-testid="bulk-result-counts"'))
    if (found.length !== 1) throw new Error('expected one result n-alert, found ' + found.length)
    return found[0].loc.source
}

const MARKUP = resultAlertMarkup()
/** FDAW-377 r2 adds this span after the skippedRoot span; absent until it lands. */
const HAS_SKIPPED_ATTESTED = MARKUP.includes('data-testid="bulk-result-skipped-attested"')

type Half = 'support' | 'supplier'
interface Counts {
    matched: number
    applied: number
    skippedRoot?: number
    skippedAttested?: number
    skippedHasEndOfSupport?: number
    skippedHasSupplier?: number
    failed?: number
    concurrentWriteDetected?: boolean
}

function render (c: Counts, half: Half): string {
    const w = mount(defineComponent({
        components: { 'n-alert': { template: '<div><slot/></div>' } },
        template: '<div>' + MARKUP + '</div>',
        setup: () => ({
            bulkResult: ref({ skippedRoot: 0, skippedAttested: 0, skippedHasEndOfSupport: 0, skippedHasSupplier: 0,
                failed: 0, concurrentWriteDetected: false, aborted: false, bulkActs: [], ...c }),
            bulkResultHalf: ref(half),
            bulkResultWithdrawn: ref(null),
        }),
    }))
    const text = w.text() // not whitespace-collapsed: the bug is a missing space
    w.unmount()
    return text
}

/** The line the operator should read: each shown sentence, in template order, joined by one space. */
function expected (c: Counts, half: Half): string {
    const parts = [c.matched + ' matched, ' + c.applied + ' ' + (half === 'supplier' ? 'assigned a supplier' : 'attested') + '.']
    if (c.skippedRoot) parts.push(c.skippedRoot + ' skipped as the release\'s own ' + (c.skippedRoot === 1 ? 'component' : 'components') + '.')
    if (HAS_SKIPPED_ATTESTED && c.skippedAttested && !c.concurrentWriteDetected) parts.push(c.skippedAttested + ' skipped: already attested.')
    if (c.skippedHasEndOfSupport) parts.push(c.skippedHasEndOfSupport + ' skipped: already hold an end of support.')
    if (c.skippedHasSupplier) parts.push(c.skippedHasSupplier + ' skipped: already have a supplier entered by a person or a rule.')
    if (c.failed) parts.push(c.failed + ' failed.')
    return parts.join(' ')
}

/** No sentence glued to the next, no double space, no other whitespace than a single space. */
function expectSeparated (text: string, label: string): void {
    expect(text, label).not.toMatch(/\.(?=\S)/)
    expect(text, label).not.toMatch(/\s{2}/)
    expect(text, label).not.toMatch(/[^\S ]/)
}

const TRAILING = ['skippedRoot', 'skippedAttested', 'skippedHasEndOfSupport', 'skippedHasSupplier', 'failed'] as const

describe('the bulk sweep result line separates its sentences (FDAW-365)', () => {
    const exact: Array<[string, Counts, Half, string]> = [
        ['support half: each sentence is separated by one space',
            { matched: 6, applied: 1, skippedRoot: 2, skippedHasEndOfSupport: 1, failed: 2 }, 'support',
            '6 matched, 1 attested. 2 skipped as the release\'s own components. 1 skipped: already hold an end of support. 2 failed.'],
        ['one root component is singular',
            { matched: 2, applied: 1, skippedRoot: 1 }, 'support',
            '2 matched, 1 attested. 1 skipped as the release\'s own component.'],
        ['supplier half',
            { matched: 3, applied: 2, skippedHasSupplier: 1 }, 'supplier',
            '3 matched, 2 assigned a supplier. 1 skipped: already have a supplier entered by a person or a rule.'],
        ['nothing skipped',
            { matched: 10, applied: 10 }, 'support',
            '10 matched, 10 attested.'],
        ['failed only, after a false v-if in between',
            { matched: 4, applied: 3, failed: 1 }, 'supplier',
            '4 matched, 3 assigned a supplier. 1 failed.'],
    ]
    for (const [name, c, half, line] of exact) {
        it(name, () => {
            const text = render(c, half)
            expect(text).toBe(line)
            expectSeparated(text, name)
        })
    }

    it.skipIf(!HAS_SKIPPED_ATTESTED)('skipped attested (FDAW-377): shown with one space, hidden under the concurrent-write alert', () => {
        const c: Counts = { matched: 11, applied: 3, skippedAttested: 3, failed: 5 }
        expect(render(c, 'support')).toBe('11 matched, 3 attested. 3 skipped: already attested. 5 failed.')
        expect(render({ ...c, concurrentWriteDetected: true }, 'support')).toBe('11 matched, 3 attested. 5 failed.')
    })

    it('every subset of the trailing counts, both halves, concurrent write on and off, a count of 1 and of 2', () => {
        let checked = 0
        for (let mask = 0; mask < 1 << TRAILING.length; mask++) {
            for (const half of ['support', 'supplier'] as const) {
                for (const concurrentWriteDetected of [false, true]) {
                    for (const k of [1, 2]) {
                        const c: Counts = { matched: 9, applied: 1, concurrentWriteDetected }
                        TRAILING.forEach((f, i) => { if (mask & (1 << i)) c[f] = k })
                        const label = JSON.stringify({ ...c, half })
                        const text = render(c, half)
                        expect(text, label).toBe(expected(c, half))
                        expectSeparated(text, label)
                        checked++
                    }
                }
            }
        }
        expect(checked).toBe(256)
    })
})
