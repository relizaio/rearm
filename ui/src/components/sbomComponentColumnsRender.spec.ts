// @vitest-environment happy-dom
//
// SAFE-71 u2: the Findings and Safety cells of the SBOM Components list, mounted (REQ-7102, REQ-7107, REQ-7108,
// REQ-7110, REQ-7112, REQ-7116). Tooltip state is read as visibility, never as node presence (SAFE-82).
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { defineComponent, h } from 'vue'
import { sbomExtraColumns, renderFindingsCell, renderSafetyCell } from './sbomComponentColumnsRender'
import { SAFETY_COLUMN_HELP, SAFETY_NOT_COUNTED_HELP, SAFETY_UNDECLARED_WITH_LEVELS_HELP } from '@/utils/sbomComponentColumns'
import { HELP_LEAVE_SETTLE_MS, helpShownByText } from './safetyHelpTapEvents'

const href = () => '/release/rel-1/sbom-component/sc-1'
const noHref = () => null

function mountNode (render: () => any) {
    return mount(defineComponent({ render }), { attachTo: document.body })
}

const countsRow = {
    sbomComponentUuid: 'sc-1',
    findings: [
        { severity: 'HIGH', analysisState: null, knownExploited: false },
        { severity: 'HIGH', analysisState: null, knownExploited: true },
        { severity: 'LOW', analysisState: 'IN_TRIAGE', knownExploited: false },
        { severity: 'MEDIUM', analysisState: 'NOT_AFFECTED', knownExploited: false }
    ]
}

const levels = [
    { schemeKey: 'IEC62304', level: 'B', levelRank: 2, issuerClass: 'SELF' },
    { schemeKey: 'IEC62304', level: 'C', levelRank: 3, issuerClass: 'VENDOR' }
]

function click (el: Element) {
    el.dispatchEvent(new window.MouseEvent('click', { bubbles: true, cancelable: true }))
}

function key (k: string) {
    document.dispatchEvent(new window.KeyboardEvent('keydown', { key: k, bubbles: true, cancelable: true }))
}

describe('sbomExtraColumns (REQ-7102, REQ-7116)', () => {
    it('no column, Findings only, Findings and Safety', () => {
        expect(sbomExtraColumns({ extended: false, safetyReadable: false, findingsHref: href })).toEqual([])
        expect(sbomExtraColumns({ extended: false, safetyReadable: true, findingsHref: href })).toEqual([])
        const one = sbomExtraColumns({ extended: true, safetyReadable: false, findingsHref: href })
        expect(one.map((c: any) => c.key)).toEqual(['findings'])
        expect((one[0] as any).title).toBe('Findings')
        const two = sbomExtraColumns({ extended: true, safetyReadable: true, findingsHref: href })
        expect(two.map((c: any) => c.key)).toEqual(['findings', 'safety'])
        const title = mountNode(() => (two[1] as any).title())
        expect(title.text()).toMatch(/^Safety\s*\?$/)
        title.unmount()
    })

    it('sets no ellipsis, fixed, width or minWidth', () => {
        for (const c of sbomExtraColumns({ extended: true, safetyReadable: true, findingsHref: href })) {
            for (const k of ['ellipsis', 'fixed', 'width', 'minWidth']) expect(Object.keys(c)).not.toContain(k)
        }
    })
})

describe('the Findings cell (REQ-7107, REQ-7110)', () => {
    afterEach(() => { document.body.innerHTML = '' })

    it('counts in order with titles, KEV and suppressed, inside the link', () => {
        const w = mountNode(() => renderFindingsCell(countsRow, href))
        const counts = w.findAll('[data-testid="sbom-findings-count"]')
        expect(counts.map(c => c.text())).toEqual(['2', '1'])
        expect(counts.map(c => c.attributes('title'))).toEqual(['2 open high', '1 open low'])
        expect(w.text()).toContain('KEV 1')
        expect(w.text()).toContain('1 suppressed')
        const a = w.find('a')
        expect(a.attributes('data-testid')).toBe('sbom-findings-link')
        expect(a.attributes('href')).toBe('/release/rel-1/sbom-component/sc-1')
        expect(a.attributes('target')).toBe('_blank')
        expect(a.attributes('rel')).toBe('noopener noreferrer')
        expect(a.attributes('title')).toBe('Open this component\'s findings')
        expect(a.attributes('aria-label')).toBe('Open this component\'s findings')
        expect(a.find('[data-testid="sbom-findings-row"]').exists()).toBe(true)
        expect(w.find('[data-testid="sbom-findings-row"]').attributes('style')).toContain('flex-wrap: wrap')
        expect(w.find('.n-tag').exists()).toBe(false)
    })

    it('no link when findingsHref gives null', () => {
        const w = mountNode(() => renderFindingsCell(countsRow, noHref))
        expect(w.find('a').exists()).toBe(false)
        expect(w.findAll('[data-testid="sbom-findings-count"]').length).toBe(2)
    })

    it('an empty list reads none; an absent one renders nothing', () => {
        const w = mountNode(() => renderFindingsCell({ findings: [] }, href))
        expect(w.find('[data-testid="sbom-findings-cell"]').text()).toBe('none')
        const w2 = mountNode(() => h('div', { 'data-testid': 'x' }, [renderFindingsCell({}, href) as any]))
        expect(w2.find('[data-testid="sbom-findings-cell"]').exists()).toBe(false)
    })
})

describe('the Safety cell (REQ-7108, REQ-7110)', () => {
    beforeEach(() => { document.body.innerHTML = '' })
    afterEach(() => {
        vi.useRealTimers()
        document.body.innerHTML = ''
    })

    const lines = (w: any) => w.findAll('[data-testid="sbom-safety-cell"] > div').map((d: any) => d.text())

    it('null safety, DECLARED, UNDECLARED and NOT_COUNTED', () => {
        expect(lines(mountNode(() => renderSafetyCell({ safety: null })))).toEqual(['-'])
        expect(lines(mountNode(() => renderSafetyCell({ safety: { state: 'DECLARED', levels, pending: false } }))))
            .toEqual(['IEC62304: C (Vendor)', 'IEC62304: B (Self)'])
        expect(lines(mountNode(() => renderSafetyCell({ safety: { state: 'UNDECLARED', levels, pending: false } }))))
            .toEqual(['undeclared', 'IEC62304: C (Vendor)', 'IEC62304: B (Self)'])
        expect(lines(mountNode(() => renderSafetyCell({ safety: { state: 'UNDECLARED', levels: [], pending: false } }))))
            .toEqual(['undeclared'])
        expect(lines(mountNode(() => renderSafetyCell({ safety: { state: 'NOT_COUNTED', levels, pending: false } }))))
            .toEqual(['-'])
    })

    it.each(['DECLARED', 'UNDECLARED', 'NOT_COUNTED'])('pending is the last line in %s', (state) => {
        const l = lines(mountNode(() => renderSafetyCell({ safety: { state, levels, pending: true } })))
        expect(l[l.length - 1]).toBe('level pending review')
    })

    it('every line wraps and no n-tag', () => {
        const w = mountNode(() => renderSafetyCell({ safety: { state: 'DECLARED', levels, pending: true } }))
        for (const d of w.findAll('[data-testid="sbom-safety-cell"] > div')) {
            expect(d.attributes('style')).toContain('overflow-wrap: anywhere')
            expect(d.attributes('style')).toContain('white-space: normal')
        }
        expect(w.find('.n-tag').exists()).toBe(false)
    })

    it('the NOT_COUNTED dash opens its help on click; Escape hides it', async () => {
        const w = mountNode(() => renderSafetyCell({ safety: { state: 'NOT_COUNTED', levels: [], pending: false } }))
        await new Promise(r => setTimeout(r, 0))
        vi.useFakeTimers()
        expect(helpShownByText(SAFETY_NOT_COUNTED_HELP)).toBe(false)
        click(w.find('[data-testid="safety-help-trigger"]').element)
        await vi.advanceTimersByTimeAsync(50)
        expect(helpShownByText(SAFETY_NOT_COUNTED_HELP)).toBe(true)
        key('Escape')
        await vi.advanceTimersByTimeAsync(HELP_LEAVE_SETTLE_MS)
        expect(helpShownByText(SAFETY_NOT_COUNTED_HELP)).toBe(false)
    })

    it('only the word undeclared carries the help of the levels under it (REQ-9812)', async () => {
        const w = mountNode(() => renderSafetyCell({ safety: { state: 'UNDECLARED', levels, pending: false } }))
        await new Promise(r => setTimeout(r, 0))
        vi.useFakeTimers()
        const triggers = w.findAll('[data-testid="safety-help-trigger"]')
        expect(triggers.map((t: any) => t.text())).toEqual(['undeclared'])
        click(triggers[0].element)
        await vi.advanceTimersByTimeAsync(50)
        expect(helpShownByText(SAFETY_UNDECLARED_WITH_LEVELS_HELP)).toBe(true)
    })

    it('the Safety title help shows on click', async () => {
        const col = sbomExtraColumns({ extended: true, safetyReadable: true, findingsHref: href })[1] as any
        const w = mountNode(() => col.title())
        await new Promise(r => setTimeout(r, 0))
        vi.useFakeTimers()
        expect(helpShownByText(SAFETY_COLUMN_HELP)).toBe(false)
        click(w.find('[data-testid="safety-help-trigger"]').element)
        await vi.advanceTimersByTimeAsync(50)
        expect(helpShownByText(SAFETY_COLUMN_HELP)).toBe(true)
    })
})

describe('server text renders as text (REQ-7112)', () => {
    afterEach(() => { document.body.innerHTML = '' })
    const evil = '<img src=x onerror=alert(1)>'

    it('in schemeKey and level', () => {
        const w = mountNode(() => renderSafetyCell({ safety: { state: 'DECLARED', pending: false,
            levels: [{ schemeKey: evil, level: evil, levelRank: 1, issuerClass: 'VENDOR' }] } }))
        expect(w.text()).toContain(`${evil}: ${evil} (Vendor)`)
        expect(w.find('img').exists()).toBe(false)
        expect(document.querySelector('img')).toBeNull()
    })

    it('in a finding severity', () => {
        const w = mountNode(() => renderFindingsCell({ findings: [{ severity: evil, analysisState: null }] }, href))
        // An unrecognised severity counts as UNASSIGNED; the title carries no markup either way.
        expect(w.find('img').exists()).toBe(false)
        expect(document.querySelector('img')).toBeNull()
        expect(w.find('[data-testid="sbom-findings-count"]').attributes('title')).toBe('1 open unassigned')
    })
})
