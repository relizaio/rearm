// @vitest-environment happy-dom
//
// FDAW-197 4.7: the release's FDA check panel, mounted with the query mocked. It runs once when shown and again on
// Check again; a profile select appears with two profiles or more; the rows are read-only.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick, ref } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NTabPane, NTabs } from 'naive-ui'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: vi.fn() } }))

const { default: Panel } = await import('./ReleaseFdaCheckPanel.vue')
const { FDA_CHECK_READ_ONLY_TEXT } = await import('@/utils/releaseFdaCheck')

const row = (rule: string, severity: string, outcome: string) =>
    ({ rule, severity, outcome, count: outcome === 'PASS' ? 0 : 1, justified: null, text: rule + ' text' })

const checked = (profileName = 'default', profiles = ['default']) => ({
    release: 'r1', profileName, profiles, state: 'CHECKED', message: null,
    releaseSbom: { serial: 's1', version: 3, sha256: 'a'.repeat(64), artifact: 'a1' },
    checker: 'rearm-cli 26.10.17', ranAt: '2026-12-01T10:00:00Z', verdict: 'NOT_READY', score: 66,
    readiness: { ruleSetVersion: '7', rows: [row('SBOM_AUTHOR', 'MUST_FIX', 'PASS'), row('SBOM_SUPPLIER', 'MUST_FIX', 'FAIL'),
        row('SBOM_RELATIONSHIP', 'REVIEW', 'FAIL')] },
    notes: [],
})

const answer = (data: any) => query.mockImplementation(async () => ({ data: { releaseFdaCheck: data } }))

async function mountPanel () {
    const w = mount(Panel, { props: { releaseUuid: 'r1' } })
    await flushPromises()
    return w
}

describe('ReleaseFdaCheckPanel (FDAW-197 3.6)', () => {
    beforeEach(() => {
        query.mockReset()
    })

    it('CHECKED: the headline, one row per row, the read-only line and no button but Check again', async () => {
        answer(checked())
        const w = await mountPanel()
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0].variables).toEqual({ release: 'r1', profileName: null })
        expect(w.find('[data-testid="release-fda-check-headline"]').text()).toContain('Release SBOM version 3 (profile default)')
        expect(w.findAll('[data-testid="release-fda-check-row"]')).toHaveLength(3)
        expect(w.text()).toContain(FDA_CHECK_READ_ONLY_TEXT)
        expect(FDA_CHECK_READ_ONLY_TEXT).toContain("fda-premarket check")
        expect(FDA_CHECK_READ_ONLY_TEXT).not.toContain("fda profile")
        const buttons = w.findAll('button')
        expect(buttons).toHaveLength(1)
        expect(buttons[0].attributes('data-testid')).toBe('release-fda-check-rerun')
        expect(w.findAll('a')).toHaveLength(0)
        expect(w.find('[data-testid="release-fda-check-group-must-fix"]').text()).toContain('SBOM_SUPPLIER text')
        expect(w.find('[data-testid="release-fda-check-group-review"]').text()).toContain('SBOM_RELATIONSHIP text')
        expect(w.find('[data-testid="release-fda-check-group-passed"]').text()).toContain('SBOM_AUTHOR text')
    })

    it('NO_RELEASE_SBOM: the served message and no rows', async () => {
        answer({ ...checked(), state: 'NO_RELEASE_SBOM', profileName: null, profiles: [], message: 'served text N',
            releaseSbom: null, checker: null, ranAt: null, verdict: null, score: null, readiness: null })
        const w = await mountPanel()
        expect(w.find('[data-testid="release-fda-check-message"]').text()).toBe('served text N')
        expect(w.findAll('[data-testid="release-fda-check-row"]')).toHaveLength(0)
        expect(w.find('[data-testid="release-fda-check-headline"]').exists()).toBe(false)
    })

    it('notes render', async () => {
        answer({ ...checked(), notes: ['Vendored code described: not checked'] })
        const w = await mountPanel()
        expect(w.find('[data-testid="release-fda-check-note"]').text()).toBe('Vendored code described: not checked')
    })

    it('with two profiles the select is shown and choosing the second sends its name', async () => {
        query.mockImplementation(async (opts: any) => ({ data: { releaseFdaCheck:
            checked(opts.variables.profileName ?? 'alpha', ['alpha', 'beta']) } }))
        const w = await mountPanel()
        const select = w.findComponent({ name: 'Select' })
        expect(w.find('[data-testid="release-fda-check-profile"]').exists()).toBe(true)
        select.vm.$emit('update:value', 'beta')
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(2)
        expect(query.mock.calls[1][0].variables).toEqual({ release: 'r1', profileName: 'beta' })
        expect(w.find('[data-testid="release-fda-check-headline"]').text()).toContain('(profile beta)')
    })

    it('r4 T-7: the profile select has a fixed 200px width and sits in the toolbar beside Check again', async () => {
        answer(checked('alpha', ['alpha', 'beta']))
        const w = await mountPanel()
        const select = w.find('[data-testid="release-fda-check-profile"]')
        expect(select.exists()).toBe(true)
        const style = select.attributes('style') ?? ''
        expect(style).toMatch(/(^|;|\s)width:\s*200px/)
        expect(style).not.toContain('min-width')
        const toolbar = w.find('.release-fda-check-toolbar')
        expect(toolbar.find('[data-testid="release-fda-check-rerun"]').exists()).toBe(true)
        expect(toolbar.find('[data-testid="release-fda-check-profile"]').exists()).toBe(true)
    })

    it('with one profile there is no select', async () => {
        answer(checked())
        const w = await mountPanel()
        expect(w.find('[data-testid="release-fda-check-profile"]').exists()).toBe(false)
    })

    it('Check again sends the query again', async () => {
        answer(checked())
        const w = await mountPanel()
        await w.find('[data-testid="release-fda-check-rerun"]').trigger('click')
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(2)
        expect(query.mock.calls[1][0].variables).toEqual({ release: 'r1', profileName: 'default' })
    })

    it('an undefined-field error says the backend does not offer the check', async () => {
        query.mockRejectedValue({ message: 'x', errors: [{ message: 'Validation error (FieldUndefined@[releaseFdaCheck])'
            + ' : Field \'releaseFdaCheck\' in type \'Query\' is undefined', extensions: { classification: 'ValidationError' } }] })
        const w = await mountPanel()
        expect(w.find('[data-testid="release-fda-check-error"]').text()).toBe('This ReARM backend does not offer the FDA check yet')
        expect(w.findAll('[data-testid="release-fda-check-row"]')).toHaveLength(0)
    })

    it('r2 T-4: no Vue warning (duplicate keys) on a CHECKED render, nor across states', async () => {
        const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
        try {
            query.mockReset()
            let n = 0
            query.mockImplementation(async () => {
                n++
                if (n === 2) throw { message: 'x', errors: [{ message: 'Not authorized' }] }
                return { data: { releaseFdaCheck: { ...checked(), notes: n === 3 ? ['note V'] : [] } } }
            })
            const w = await mountPanel()
            expect(w.findAll('[data-testid="release-fda-check-row"]')).toHaveLength(3)
            await w.find('[data-testid="release-fda-check-rerun"]').trigger('click')
            await flushPromises()
            expect(w.find('[data-testid="release-fda-check-error"]').exists()).toBe(true)
            await w.find('[data-testid="release-fda-check-rerun"]').trigger('click')
            await flushPromises()
            expect(w.find('[data-testid="release-fda-check-note"]').text()).toBe('note V')
            const vueWarnings = warn.mock.calls.map(c => c.map(String).join(' ')).filter(t => t.includes('[Vue warn]'))
            expect(vueWarnings).toEqual([])
        } finally {
            warn.mockRestore()
        }
    })

    // r3 T-6: an answer with a message (NO_RELEASE_SBOM or UNREADABLE) followed by a CHECKED one logged the
    // duplicate-key warning while the body was an n-space; it is a plain flex div now.
    for (const state of ['NO_RELEASE_SBOM', 'UNREADABLE']) {
        it(`r3 T-6: no Vue warning (duplicate keys) on ${state} then CHECKED, nor back`, async () => {
            const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
            try {
                let n = 0
                query.mockImplementation(async () => {
                    n++
                    if (n % 2 === 1) {
                        return { data: { releaseFdaCheck: { ...checked(), state, message: 'served text ' + state,
                            releaseSbom: null, checker: null, ranAt: null, verdict: null, score: null, readiness: null,
                            notes: state === 'UNREADABLE' ? ['note U'] : [] } } }
                    }
                    return { data: { releaseFdaCheck: { ...checked(), notes: ['note V', 'note W'] } } }
                })
                const w = await mountPanel()
                expect(w.find('[data-testid="release-fda-check-message"]').text()).toBe('served text ' + state)
                expect(w.findAll('[data-testid="release-fda-check-row"]')).toHaveLength(0)
                await w.find('[data-testid="release-fda-check-rerun"]').trigger('click')
                await flushPromises()
                expect(w.find('[data-testid="release-fda-check-message"]').exists()).toBe(false)
                expect(w.find('[data-testid="release-fda-check-headline"]').exists()).toBe(true)
                expect(w.findAll('[data-testid="release-fda-check-row"]')).toHaveLength(3)
                expect(w.findAll('[data-testid="release-fda-check-note"]')).toHaveLength(2)
                await w.find('[data-testid="release-fda-check-rerun"]').trigger('click')
                await flushPromises()
                expect(w.find('[data-testid="release-fda-check-message"]').text()).toBe('served text ' + state)
                expect(w.findAll('[data-testid="release-fda-check-row"]')).toHaveLength(0)
                expect(query).toHaveBeenCalledTimes(3)
                const vueWarnings = warn.mock.calls.map(c => c.map(String).join(' ')).filter(t => t.includes('[Vue warn]'))
                expect(vueWarnings).toEqual([])
            } finally {
                warn.mockRestore()
            }
        })
    }

    it('r2 T-5: in a show:lazy tab pane a return to the tab neither re-runs the check nor drops the chosen profile', async () => {
        query.mockImplementation(async (opts: any) => ({ data: { releaseFdaCheck:
            checked(opts.variables.profileName ?? 'alpha', ['alpha', 'beta']) } }))
        const tab = ref('other')
        // As ReleaseView's n-tabs (animated): its panes carry v-if, so the template compiler keys them, as here.
        const Host = defineComponent({
            setup: () => () => h(NTabs, { value: tab.value, animated: true, 'onUpdate:value': (v: string) => { tab.value = v } }, () => [
                h(NTabPane, { key: 'other', name: 'other', tab: 'Other' }, () => h('div', 'other')),
                h(NTabPane, { key: 'fdaCheck', name: 'fdaCheck', tab: 'FDA check', displayDirective: 'show:lazy' },
                    () => h(Panel, { releaseUuid: 'r1' })),
            ]),
        })
        const w = mount(Host)
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(0)
        tab.value = 'fdaCheck'
        await nextTick()
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(1)
        w.findComponent({ name: 'Select' }).vm.$emit('update:value', 'beta')
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(2)
        tab.value = 'other'
        await nextTick()
        await flushPromises()
        tab.value = 'fdaCheck'
        await nextTick()
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(2)
        expect(w.find('[data-testid="release-fda-check-headline"]').text()).toContain('(profile beta)')
    })

    it('r2 T-5: another release starts over on the default profile', async () => {
        query.mockImplementation(async (opts: any) => ({ data: { releaseFdaCheck:
            { ...checked(opts.variables.profileName ?? 'alpha', ['alpha', 'beta']), release: opts.variables.release } } }))
        const w = await mountPanel()
        w.findComponent({ name: 'Select' }).vm.$emit('update:value', 'beta')
        await flushPromises()
        await w.setProps({ releaseUuid: 'r2' })
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(3)
        expect(query.mock.calls[2][0].variables).toEqual({ release: 'r2', profileName: null })
        expect(w.find('[data-testid="release-fda-check-headline"]').text()).toContain('(profile alpha)')
    })
})
