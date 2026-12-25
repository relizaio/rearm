// @vitest-environment happy-dom
//
// The dialog behind the KEV tag: which ids of a finding it asks the KEV catalogs for, what it shows when one of them
// is listed, and what it says when none is, when some were not asked and when a question fails.
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a) } }))
vi.mock('naive-ui', async (original) => ({
    ...await original<typeof import('naive-ui')>(),
    NModal: { props: ['show'], template: '<div v-if="show"><slot name="header"/><slot/></div>' }
}))

const { default: KevDetailsModal } = await import('./KevDetailsModal.vue')

const NOT_LISTED = 'No KEV catalog of this organization lists this vulnerability. No source is recorded for this mark.'
const SIX_NOT_LISTED = 'This vulnerability has 6 CVE ids. None of the first 5 is listed by a KEV catalog of this organization; '
    + 'the others were not checked here.'
const FAILED = 'Failed to load KEV details. Please try again.'
const cve = (n: number) => `CVE-2024-000${n}`
const six = { id: cve(1), aliases: [2, 3, 4, 5, 6].map(n => ({ aliasId: cve(n) })) }

let listed: Record<string, any>
let failing: string[]
const asked = () => query.mock.calls.map(c => c[0].variables.cveId)

const details = (cveId: string, source = 'CISA') => ({
    cveId, ransomwareStatus: 'KNOWN', assertions: [{ source, vulnerabilityName: `Name of ${cveId}`, revokedDate: null }]
})

async function open(finding: any, orgUuid = 'org-1') {
    const w = mount(KevDetailsModal, { props: { show: false, orgUuid, finding: null } })
    await w.setProps({ show: true, finding })
    await flushPromises()
    return w
}

beforeEach(() => {
    listed = {}
    failing = []
    query.mockReset()
    query.mockImplementation(async ({ variables }: any) => {
        if (failing.includes(variables.cveId)) throw new Error('Not authorized')
        return { data: { kevRecordDetails: listed[variables.cveId] ?? null } }
    })
    vi.spyOn(console, 'error').mockImplementation(() => {})
})

describe('a finding no KEV catalog lists', () => {
    it('says so, with no "Reported by" and no empty labels', async () => {
        const w = await open({ id: cve(1), aliases: [] })
        expect(w.text()).toContain(NOT_LISTED)
        expect(w.text()).not.toContain('Reported by')
        expect(w.text()).not.toContain('Ransomware campaign use')
        expect(w.text()).not.toContain('View in CISA KEV catalog')
        expect(asked()).toEqual([cve(1)])
    })

    it('asks each of its CVE ids before it says so', async () => {
        const w = await open({ id: cve(1), aliases: [{ aliasId: cve(2) }] })
        expect(asked()).toEqual([cve(1), cve(2)])
        expect(w.text()).toContain(NOT_LISTED)
        expect(w.text()).toContain(`Known Exploited Vulnerability: ${cve(1)}`)
        expect(w.find('[data-testid="kev-finding-id"]').exists()).toBe(false)
    })

    it('has no text that names a scanner, nor the sentence it had before', () => {
        const source = readFileSync(resolve(__dirname, 'KevDetailsModal.vue'), 'utf8')
        expect(source).not.toContain('Dependency-Track')
        expect(source).not.toContain('known-exploited by any source')
    })

    it('treats an answer without entries like no answer', async () => {
        listed[cve(1)] = { cveId: cve(1), assertions: [] }
        expect((await open({ id: cve(1) })).text()).toContain(NOT_LISTED)
    })
})

describe('a finding a KEV catalog lists', () => {
    it('listed by its own id: one question', async () => {
        listed[cve(1)] = details(cve(1))
        const w = await open({ id: cve(1), aliases: [{ aliasId: cve(2) }] })
        expect(asked()).toEqual([cve(1)])
        expect(w.text()).toContain('Reported by')
        expect(w.text()).toContain('CISA')
        expect(w.text()).not.toContain(NOT_LISTED)
        expect(w.find('[data-testid="kev-finding-id"]').exists()).toBe(false)
    })

    it('listed by an alias: shows that entry, names both ids and links to the listed one', async () => {
        listed[cve(2)] = details(cve(2))
        const w = await open({ id: cve(1), aliases: [{ aliasId: 'GHSA-aaaa-bbbb-cccc' }, { aliasId: cve(2) }] })
        expect(asked()).toEqual([cve(1), cve(2)])
        expect(w.text()).toContain(`Name of ${cve(2)}`)
        expect(w.text()).toContain(`Known Exploited Vulnerability: ${cve(2)}`)
        expect(w.find('[data-testid="kev-finding-id"]').text()).toBe(`(finding ${cve(1)})`)
        const links = w.findAll('a').map(a => a.attributes('href'))
        expect(links.some(l => l?.includes('cisa.gov') && l.endsWith(cve(2)))).toBe(true)
        expect(links.some(l => l?.includes('osv.dev') && l.endsWith(cve(2)))).toBe(true)
    })

    it('an advisory id with a CVE alias, given as plain text: only the CVE is asked', async () => {
        listed[cve(2)] = details(cve(2), 'VULNCHECK')
        const w = await open({ id: 'GHSA-aaaa-bbbb-cccc', aliases: [cve(2)] })
        expect(asked()).toEqual([cve(2)])
        expect(w.text()).toContain('VULNCHECK')
        expect(w.text()).not.toContain('View in CISA KEV catalog')
    })

    it('a distribution id without an alias is asked as it stands, with one question', async () => {
        listed['DEBIAN-CVE-2024-0001'] = details(cve(1))
        const w = await open({ id: 'DEBIAN-CVE-2024-0001', aliases: [] })
        expect(asked()).toEqual(['DEBIAN-CVE-2024-0001'])
        expect(w.text()).toContain(`Name of ${cve(1)}`)
        expect(w.find('[data-testid="kev-finding-id"]').text()).toBe('(finding DEBIAN-CVE-2024-0001)')
    })

    it('a distribution id is asked before its aliases', async () => {
        await open({ id: 'DEBIAN-CVE-2024-0001', aliases: [{ aliasId: cve(1) }] })
        expect(asked()).toEqual(['DEBIAN-CVE-2024-0001', cve(1)])
    })

    it('an id that names no CVE, without a CVE alias, is asked itself', async () => {
        await open({ id: 'RHSA-2024:1', aliases: [{ aliasId: 'GHSA-aaaa-bbbb-cccc' }] })
        expect(asked()).toEqual(['RHSA-2024:1'])
    })

    it('an id that appears twice is asked once', async () => {
        await open({ id: cve(1), aliases: [cve(1), cve(2), cve(2)] })
        expect(asked()).toEqual([cve(1), cve(2)])
    })
})

describe('the limit of five questions', () => {
    it('five ids, none listed: all are asked, the plain sentence', async () => {
        const w = await open({ id: cve(1), aliases: six.aliases.slice(0, 4) })
        expect(asked()).toEqual([1, 2, 3, 4, 5].map(cve))
        expect(w.text()).toContain(NOT_LISTED)
    })

    it('six ids, none of the first five listed: says that the others were not checked', async () => {
        listed[cve(6)] = details(cve(6))
        const w = await open(six)
        expect(asked()).toEqual([1, 2, 3, 4, 5].map(cve))
        expect(w.text()).toContain(SIX_NOT_LISTED)
        expect(w.text()).not.toContain('No source is recorded')
        expect(w.text()).not.toContain('No KEV catalog of this organization lists')
    })

    it('six ids, the third listed: its entry, after three questions', async () => {
        listed[cve(3)] = details(cve(3))
        const w = await open(six)
        expect(asked()).toEqual([1, 2, 3].map(cve))
        expect(w.text()).toContain(`Name of ${cve(3)}`)
        expect(w.text()).not.toContain('were not checked')
    })
})

describe('a question that is not answered', () => {
    it.each([1, 3, 5])('six ids, question %i fails: says that loading failed, not that nothing is listed', async (n) => {
        failing = [cve(n)]
        const w = await open(six)
        expect(w.text()).toContain(FAILED)
        expect(w.text()).not.toContain('listed by a KEV catalog')
        expect(w.text()).not.toContain('No KEV catalog')
    })

    it('without an organization nothing is asked, and nothing is said about a listing', async () => {
        const w = await open({ id: cve(1) }, '')
        expect(asked()).toEqual([])
        expect(w.text()).toContain(FAILED)
        expect(w.text()).not.toContain('No KEV catalog')
    })

    it('says nothing about a listing while it is loading', async () => {
        query.mockReturnValue(new Promise(() => {}))
        const w = await open({ id: cve(1) })
        expect(w.text()).not.toContain('No KEV catalog')
        expect(w.text()).not.toContain(FAILED)
    })

    it('works again when it is opened again', async () => {
        failing = [cve(1)]
        const w = await open({ id: cve(1) })
        failing = []
        listed[cve(1)] = details(cve(1))
        await w.setProps({ show: false })
        await w.setProps({ show: true })
        await flushPromises()
        expect(w.text()).toContain(`Name of ${cve(1)}`)
        expect(w.text()).not.toContain(FAILED)
    })
})

describe('closed or reopened while a question is open', () => {
    it('a closed dialog asks no further id, and a late answer does not replace the next finding', async () => {
        let answerFirst: (v: any) => void = () => {}
        query.mockImplementationOnce(() => new Promise(resolve => { answerFirst = resolve }))
        const w = await open({ id: cve(1), aliases: [cve(2)] })
        await w.setProps({ show: false })
        listed[cve(7)] = details(cve(7))
        await w.setProps({ show: true, finding: { id: cve(7) } })
        await flushPromises()
        answerFirst({ data: { kevRecordDetails: details(cve(1)) } })
        await flushPromises()
        expect(asked()).toEqual([cve(1), cve(7)])
        expect(w.text()).toContain(`Name of ${cve(7)}`)
        expect(w.text()).not.toContain(`Name of ${cve(1)}`)
    })
})
