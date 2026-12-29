// @vitest-environment happy-dom
//
// T-1406 to T-1414: the participation view shows the server's rows as they came, explains from the component's own
// properties why a feature set may be missing, and renders every key, value and pattern text as text.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { NCollapse } from 'naive-ui'
import { readFileSync } from 'fs'
import { fileURLToPath, URL as NodeURL } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))

const { default: FeatureSetParticipation } = await import('./FeatureSetParticipation.vue')
const { default: RepositoryPropertiesTable } = await import('./RepositoryPropertiesTable.vue')
const { default: graphqlQueries } = await import('@/utils/graphqlQueries')
const { PROPERTY_SOURCES } = await import('@/utils/propertyPatterns')
const T = await import('@/utils/featureSetParticipation')
const F = await import('@/utils/featureSetParticipationFixtures')

const ORG_SYNC_LABEL = PROPERTY_SOURCES.find(s => s.value === 'ORG_SYNC')!.label
const CI_KEY_LABEL = PROPERTY_SOURCES.find(s => s.value === 'CI_KEY')!.label

type Answer = any | Error | Promise<any>

/** The query spy answers by document: the participation document of either mode, or the properties document. */
function answer (participation: Answer, properties: Answer) {
    query.mockImplementation(({ query: doc }: any) => {
        const isParticipation = doc === graphqlQueries.FeatureSetParticipationOfComponentGql ||
            doc === graphqlQueries.FeatureSetParticipationOfBranchGql
        const isBranch = doc === graphqlQueries.FeatureSetParticipationOfBranchGql ||
            doc === graphqlQueries.ParticipationPropertiesOfBranchGql
        const value = isParticipation ? participation : properties
        if (value instanceof Error) return Promise.reject(value)
        if (value instanceof Promise) return value
        if (isParticipation) {
            return Promise.resolve({ data: { [isBranch ? 'featureSetParticipationOfBranch' : 'featureSetParticipationOfComponent']: value } })
        }
        return Promise.resolve({ data: isBranch ? { branch: { uuid: 'br-dev', componentDetails: value } } : { component: value } })
    })
}

async function mountView (props: Record<string, any>) {
    const w = mount(FeatureSetParticipation, { props, global: { stubs: { RouterLink: RouterLinkStub } }, attachTo: document.body })
    await flushPromises()
    return w
}

/** The rows of the table as cell texts, header excluded. */
const tableRows = (w: any): string[][] => w.findAll('tbody tr')
    .filter((tr: any) => tr.attributes('data-testid') !== 'property-row')
    .map((tr: any) => tr.findAll('td').map((td: any) => td.text()))
const headers = (w: any): string[] => w.findAll('thead th').map((th: any) => th.text())

/** F-1: the why-not item is collapsed while the table has rows; open it the way the user does. */
async function expandWhyNot (w: any) {
    const collapse = w.findComponent(NCollapse)
    expect(collapse.props('expandedNames')).toEqual([])
    expect(w.text()).not.toContain(T.WHY_NOT_RULE)
    collapse.vm.$emit('update:expandedNames', ['why-not'])
    await flushPromises()
    expect(w.text()).toContain(T.WHY_NOT_RULE)
}

const callsOf = () => query.mock.calls.map((c: any[]) => c[0])

beforeEach(() => {
    query.mockReset()
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(F.NOW)
})
afterEach(() => {
    vi.useRealTimers()
    document.body.innerHTML = ''
})

describe('component mode (T-1406)', () => {
    it('T-1406 two no-cache reads, seven sorted rows, branch, exclusion and Included-by cells', async () => {
        answer(F.F_COMPONENT(), F.PR_LIST())
        const w = await mountView({ mode: 'component', componentUuid: 'comp-a', componentName: 'payments-api' })
        const calls = callsOf()
        expect(calls).toHaveLength(2)
        expect(calls).toContainEqual({ query: graphqlQueries.FeatureSetParticipationOfComponentGql, variables: { componentUuid: 'comp-a' }, fetchPolicy: 'no-cache' })
        expect(calls).toContainEqual({ query: graphqlQueries.ParticipationPropertiesOfComponentGql, variables: { componentUuid: 'comp-a' }, fetchPolicy: 'no-cache' })

        expect(headers(w)).toEqual(['Product', 'Feature Set', 'Branch', 'Requirement Type', 'Included by'])
        const rows = tableRows(w)
        expect(rows.map(r => r[1])).toEqual(['FS1', 'FS2', 'FS3', 'FS4', 'FS5', 'FS6', 'FS7'])
        expect(rows.map(r => r[2])).toEqual(['main', 'main', 'main', 'main', 'develop', 'main', 'develop'])
        expect(rows[3][3]).toContain('REQUIRED')
        expect(rows[3][3]).toContain('Excluded from auto-integrate')
        expect(rows.filter(r => r[3].includes('Excluded from auto-integrate'))).toHaveLength(1)
        for (const i of [0, 6]) {
            expect(rows[i][4]).toContain('Property pattern')
            expect(rows[i][4]).toContain('team = payments')
            expect(rows[i][4]).toContain(ORG_SYNC_LABEL)
            expect(rows[i][4]).toContain('Org-wide sync')
        }
        for (const i of [1, 3, 5]) expect(rows[i][4]).toBe('Manual entry')
        for (const i of [2, 4]) {
            expect(rows[i][4]).toContain('Name pattern')
            expect(rows[i][4]).toContain('^payments-api$')
        }
        expect(callsOf()).toHaveLength(2)
    })
})

describe('branch mode, BRANCH READ only (T-1407)', () => {
    it('T-1407 two reads, the rows as returned, hidden matchedBy and hidden properties', async () => {
        answer(F.F_BRANCH_DEVELOP_READER(), F.PR_NULL())
        const w = await mountView({ mode: 'branch', branchUuid: 'br-dev', branchName: 'develop', componentName: 'payments-api' })
        const calls = callsOf()
        expect(calls).toHaveLength(2)
        expect(calls).toContainEqual({ query: graphqlQueries.FeatureSetParticipationOfBranchGql, variables: { branchUuid: 'br-dev' }, fetchPolicy: 'no-cache' })
        expect(calls).toContainEqual({ query: graphqlQueries.ParticipationPropertiesOfBranchGql, variables: { branchUuid: 'br-dev' }, fetchPolicy: 'no-cache' })

        expect(headers(w)).not.toContain('Branch')
        const rows = tableRows(w)
        expect(rows.map(r => r[1])).toEqual(['FS5', 'FS7'])
        const fs7 = rows[1][3]
        expect(fs7).toContain('Property pattern')
        expect(fs7).toContain('Matched properties are hidden: they need read access to this component.')
        expect(fs7).not.toContain('team')
        expect(fs7).not.toContain('payments')

        await expandWhyNot(w)
        expect(callsOf()).toHaveLength(2)
        const block = w.find('[data-testid="why-not-properties"]')
        expect(block.text()).toBe(T.PROPERTIES_HIDDEN)
        expect(w.findComponent(RepositoryPropertiesTable).exists()).toBe(false)
        expect(w.text()).not.toContain(T.NO_VCS)
        expect(w.text()).not.toContain(T.NO_PROPERTIES)
        expect(w.text()).toContain(T.WHY_NOT_BRANCH_RULE)
    })
})

describe('nothing includes the item (T-1408)', () => {
    it('T-1408 component mode: empty text, the section open by itself, the no-match text and the properties table', async () => {
        answer([], F.PR_LIST())
        const w = await mountView({ mode: 'component', componentUuid: 'comp-a' })
        expect(w.text()).toContain('No feature sets include this item.')
        expect(w.findComponent(NCollapse).props('expandedNames')).toEqual(['why-not'])
        expect(w.text()).toContain(T.WHY_NOT_RULE)
        expect(w.text()).toContain('No pattern of a feature set with auto-integrate enabled matches this component, ' +
            'and no feature set has a manual entry for it.')
        expect(T.NO_MATCH_COMPONENT).toBe('No pattern of a feature set with auto-integrate enabled matches this component, ' +
            'and no feature set has a manual entry for it.')
        const table = w.findComponent(RepositoryPropertiesTable)
        expect(table.exists()).toBe(true)
        expect(table.props('properties')).toEqual(F.PR_LIST().properties)
        expect(table.props('canClear')).toBe(false)
        const cells = table.findAll('[data-testid="property-row"]').map((r: any) => r.findAll('td').map((td: any) => td.text()))
        expect(cells.map(c => [c[0], c[1]])).toEqual([['team', 'payments'], ['tier', '1'], ['team', 'payments']])
        expect(cells.map(c => c[2])).toEqual([ORG_SYNC_LABEL, ORG_SYNC_LABEL, CI_KEY_LABEL])
        // T-1411 through this mount: the two ORG_SYNC rows are 55 days old, the CI_KEY row 6.
        const tags = table.findAll('[data-testid="property-row"]').map((r: any) => r.find('[data-testid="stale-tag"]'))
        expect(tags.map((t: any) => t.exists())).toEqual([true, true, false])
        expect(tags[0].attributes('title')).toBe('Not synced for 55 days. Property patterns still use these values.')
        expect(w.text()).not.toContain(T.WHY_NOT_BRANCH_RULE)
    })

    it('T-1408 branch mode: the branch no-match text', async () => {
        answer([], F.PR_LIST())
        const w = await mountView({ mode: 'branch', branchUuid: 'br-dev' })
        expect(w.text()).toContain(T.NO_MATCH_BRANCH)
        expect(w.text()).not.toContain(T.NO_MATCH_COMPONENT)
    })
})

describe('the auto-integrate rule (T-2802, T-2803)', () => {
    it('T-2802 branch mode, nothing listed (world L): the section open, the rule and the new no-match text, two reads', async () => {
        answer([], F.PR_NULL())
        const w = await mountView({ mode: 'branch', branchUuid: 'br-dev' })
        expect(w.findComponent(NCollapse).props('expandedNames')).toEqual(['why-not'])
        const section = w.find('.whyNot').text()
        expect(section).toContain(T.WHY_NOT_AUTO_INTEGRATE_RULE)
        expect(section).toContain(T.NO_MATCH_BRANCH)
        expect(section).not.toContain('and no pattern places the component at this branch.')
        const calls = callsOf()
        expect(calls).toHaveLength(2)
        expect(calls.map(c => c.query)).toEqual(expect.arrayContaining([
            graphqlQueries.FeatureSetParticipationOfBranchGql, graphqlQueries.ParticipationPropertiesOfBranchGql
        ]))
        for (const c of calls) expect(c.variables).toEqual({ branchUuid: 'br-dev' })
    })

    it('T-2803 component mode with rows: collapsed, then the rule right after the general rule, no no-match text', async () => {
        answer(F.F_COMPONENT(), F.PR_LIST())
        const w = await mountView({ mode: 'component', componentUuid: 'comp-a' })
        await expandWhyNot(w)
        const rules = w.findAll('[data-testid="why-not-auto-integrate-rule"]')
        expect(rules).toHaveLength(1)
        expect(rules[0].text()).toBe(T.WHY_NOT_AUTO_INTEGRATE_RULE)
        expect(w.find('[data-testid="why-not-rule"]').element.nextElementSibling).toBe(rules[0].element)
        expect(w.find('[data-testid="no-match"]').exists()).toBe(false)
        expect(callsOf()).toHaveLength(2)
    })
})

describe('no VCS repository, no properties (T-1409)', () => {
    for (const [fixture, text, other] of [
        [F.PR_EMPTY_NOVCS, 'NO_VCS', 'NO_PROPERTIES'],
        [F.PR_EMPTY_VCS, 'NO_PROPERTIES', 'NO_VCS']
    ] as const) {
        it(`T-1409 rows exist: collapsed, then ${text} and no table, no no-match text`, async () => {
            answer(F.F_COMPONENT(), fixture())
            const w = await mountView({ mode: 'component', componentUuid: 'comp-a' })
            expect(w.find('[data-testid="why-not-properties"]').exists()).toBe(false)
            await expandWhyNot(w)
            expect(w.text()).not.toContain(T.NO_MATCH_COMPONENT)
            expect(w.find('[data-testid="why-not-properties"]').text()).toBe((T as any)[text])
            expect(w.text()).not.toContain((T as any)[other])
            expect(w.findComponent(RepositoryPropertiesTable).exists()).toBe(false)
        })
    }
})

describe('errors (T-1410)', () => {
    it('T-1410 a failed participation query: the fixed text only, no server message, no section', async () => {
        answer(new Error('Not authorized <b>x</b>'), F.PR_LIST())
        const w = await mountView({ mode: 'component', componentUuid: 'comp-a' })
        expect(w.text()).toContain('Could not load the feature sets.')
        expect(T.PARTICIPATION_LOAD_ERROR).toBe('Could not load the feature sets.')
        expect(w.find('table').exists()).toBe(false)
        expect(w.findComponent(NCollapse).exists()).toBe(false)
        expect(w.text()).not.toContain(T.NO_MATCH_COMPONENT)
        expect(w.text()).not.toContain('Not authorized')
        expect(w.find('b').exists()).toBe(false)
    })

    it('T-1410 a failed properties query: the rows, and the fixed text in the properties block', async () => {
        answer(F.F_COMPONENT(), new Error('boom'))
        const w = await mountView({ mode: 'component', componentUuid: 'comp-a' })
        expect(tableRows(w)).toHaveLength(7)
        await expandWhyNot(w)
        expect(w.find('[data-testid="why-not-properties"]').text()).toBe('Could not load the repository properties.')
        expect(w.text()).not.toContain('boom')
    })
})

describe('hostile text (T-1412)', () => {
    it('T-1412 matched values and pattern text render as literal text: no element, no link, spaces kept', async () => {
        const fs1 = {
            ...F.FS[1],
            matchedBy: [
                { key: '__proto__', value: '<img src=x onerror="window.__x=1">', source: 'CI_KEY' },
                { key: 'team', value: '  pay ', source: 'ORG_SYNC' },
                { key: 'docs', value: 'javascript:alert(1)', source: 'CI_KEY' }
            ]
        }
        const fs3 = { ...F.FS[3], sourcePattern: { uuid: 'pat-h', pattern: '<img src=x onerror="window.__y=1">', matchTarget: 'NAME' } }
        const props = {
            uuid: 'comp-a',
            vcs: 'vcs-x',
            properties: [{ key: 'javascript:alert(1)', value: 'https://evil.example/p?q=1', source: 'CI_KEY', syncedAt: '2026-12-20T08:00:00Z' }]
        }
        answer([fs1, fs3], props)
        const w = await mountView({ mode: 'component', componentUuid: 'comp-a' })
        expect(w.text()).toContain('__proto__ = <img src=x onerror="window.__x=1">')
        expect(w.text()).toContain('docs = javascript:alert(1)')
        expect(w.text()).toContain('<img src=x onerror="window.__y=1">')
        expect(w.find('img').exists()).toBe(false)
        expect(document.querySelector('img')).toBeNull()
        expect((window as any).__x).toBeUndefined()
        expect((window as any).__y).toBeUndefined()
        const entries = w.findAll('[data-testid="matched-by-entry"]')
        expect(entries[1].element.textContent).toBe('team =   pay ')
        expect(entries[1].attributes('style')).toContain('white-space: pre-wrap')
        expect(w.find('[data-testid="name-pattern"]').attributes('style')).toContain('white-space: pre-wrap')

        await expandWhyNot(w)
        const table = w.findComponent(RepositoryPropertiesTable)
        expect(table.text()).toContain('javascript:alert(1)')
        expect(table.text()).toContain('https://evil.example/p?q=1')
        for (const a of Array.from(document.querySelectorAll('a'))) {
            const href = a.getAttribute('href') ?? ''
            expect(href).not.toContain('evil.example')
            expect(href).not.toContain('javascript:')
        }
    })
})

describe('the Included-by cell (T-2804, T-2805)', () => {
    it('T-2804 every multi-part cell is a flex container of separate parts, styled inline (world C)', async () => {
        const FS1x = { ...F.FS[1], matchedBy: [F.M, { key: 'tier', value: '1', source: 'CI_KEY' }] }
        const FS7h = { ...F.FS[7], matchedBy: null }
        const FSp = { ...F.FS[6], source: 'PATTERN', sourcePattern: null }
        const FSn = { ...F.FS[5], sourcePattern: F.P, matchedBy: [] }
        answer([FS1x, F.FS[2], F.FS[3], FS7h, FSp, FSn], F.PR_LIST())
        const w = await mountView({ mode: 'component', componentUuid: 'comp-a' })
        const trs = w.findAll('tbody tr').filter((tr: any) => tr.attributes('data-testid') !== 'property-row')
        expect(trs.map((tr: any) => tr.findAll('td')[1].text())).toEqual(['FS1', 'FS2', 'FS3', 'FS5', 'FS6', 'FS7'])
        const cells = trs.map((tr: any) => tr.findAll('td')[4])
        const [fs1, fs2, fs3, fs5, fs6, fs7] = cells

        expect(fs2.text()).toBe('Manual entry')
        expect(fs6.text()).toBe('Pattern')
        for (const c of [fs2, fs6]) expect(c.find('[data-testid="included-by"]').exists()).toBe(false)

        const containerOf = (cell: any, label: string): Element => {
            const found = cell.findAll('[data-testid="included-by"]')
            expect(found).toHaveLength(1)
            const style = found[0].attributes('style')
            for (const part of ['display: inline-flex', 'flex-wrap: wrap', 'gap: 4px', 'align-items: center']) {
                expect(style).toContain(part)
            }
            const el = found[0].element as Element
            expect(el.firstElementChild!.tagName).toBe('SPAN')
            expect(el.firstElementChild!.textContent).toBe(label)
            return el
        }

        const c3 = containerOf(fs3, 'Name pattern')
        expect(c3.children[1].tagName).toBe('CODE')
        expect(c3.children[1].textContent).toBe('^payments-api$')

        containerOf(fs1, 'Property pattern')
        const matched = fs1.findAll('[data-testid="matched-by"]')
        expect(matched).toHaveLength(2)
        for (const m of matched) {
            expect(m.attributes('style')).toContain('display: inline-flex')
            expect(m.attributes('style')).toContain('gap: 4px')
            expect(m.findAll('.n-tag')).toHaveLength(2)
        }
        expect(fs1.findAll('[data-testid="matched-by-entry"]').map((e: any) => e.text())).toEqual(['team = payments', 'tier = 1'])

        const c7 = containerOf(fs7, 'Property pattern')
        const hidden = c7.children[1]
        expect(hidden.tagName).toBe('SPAN')
        expect(hidden.textContent).toBe('Matched properties are hidden: they need read access to this component.')
        const hiddenStyle = hidden.getAttribute('style') ?? ''
        expect(hiddenStyle.includes('color: #777') || hiddenStyle.includes('rgb(119, 119, 119)')).toBe(true)

        const c5 = containerOf(fs5, 'Property pattern')
        expect(c5.textContent).toBe('Property pattern-')
        expect(c5.children).toHaveLength(1)
    })

    it('T-2805 the script builds no element with a class, and the scoped style has no cell selectors', () => {
        const sfc = parseSfc(readFileSync(fileURLToPath(new NodeURL('./FeatureSetParticipation.vue', import.meta.url)), 'utf8')).descriptor
        const setup = (sfc.scriptSetup?.content ?? '')
            .replace(/\/\*[\s\S]*?\*\//g, '')
            .replace(/(^|[^:])\/\/.*$/gm, '$1')
        expect(setup.length).toBeGreaterThan(0)
        for (const k of ['class:', "'class'", '"class"']) expect(setup).not.toContain(k)
        const scoped = sfc.styles.filter(s => s.scoped).map(s => s.content).join('\n')
        expect(scoped).toContain('.whyNot')
        expect(scoped).not.toContain('.includedBy')
        expect(scoped).not.toContain('.matchedBy')
    })
})

describe('links (T-1413)', () => {
    it('T-1413 the only links are the product and feature set routes, from uuids', async () => {
        answer(F.F_COMPONENT(), F.PR_LIST())
        const w = await mountView({ mode: 'component', componentUuid: 'comp-a' })
        const links = w.findAllComponents(RouterLinkStub)
        expect(links).toHaveLength(14)
        const product = { name: 'ProductsOfOrg', params: { orguuid: 'org-1', compuuid: 'prod-1' } }
        const sets = links.filter(l => (l.props('to') as any).params.branchuuid)
        expect(links.filter(l => !(l.props('to') as any).params.branchuuid).map(l => l.props('to'))).toEqual(Array(7).fill(product))
        expect(sets.map(l => l.props('to'))).toEqual([1, 2, 3, 4, 5, 6, 7].map(n => ({
            name: 'ProductsOfOrg', params: { orguuid: 'org-1', compuuid: 'prod-1', branchuuid: `fs-${n}` }
        })))
        expect(w.findAll('a').length).toBe(links.length)
    })
})

describe('a stale answer is dropped (T-1414)', () => {
    it('T-1414 the answer of the earlier load arriving last does not replace the later rows', async () => {
        let releaseFirst: (v: any) => void = () => {}
        const first = new Promise(resolve => { releaseFirst = resolve })
        query.mockImplementation(({ query: doc, variables }: any) => {
            const isParticipation = doc === graphqlQueries.FeatureSetParticipationOfComponentGql
            if (variables.componentUuid === 'comp-a') {
                return isParticipation ? first : Promise.resolve({ data: { component: F.PR_LIST() } })
            }
            return Promise.resolve({ data: isParticipation ? { featureSetParticipationOfComponent: [F.FS[2]] } : { component: F.PR_EMPTY_VCS() } })
        })
        const w = mount(FeatureSetParticipation, { props: { mode: 'component', componentUuid: 'comp-a' }, global: { stubs: { RouterLink: RouterLinkStub } } })
        await flushPromises()
        await w.setProps({ componentUuid: 'comp-b' })
        await flushPromises()
        releaseFirst({ data: { featureSetParticipationOfComponent: F.F_COMPONENT() } })
        await flushPromises()
        expect(tableRows(w).map(r => r[1])).toEqual(['FS2'])
        // F-9: four calls in all, the participation document twice, the second time for comp-b.
        const calls = callsOf()
        expect(calls).toHaveLength(4)
        const participation = calls.filter(c => c.query === graphqlQueries.FeatureSetParticipationOfComponentGql)
        expect(participation.map(c => c.variables)).toEqual([{ componentUuid: 'comp-a' }, { componentUuid: 'comp-b' }])
        // The late comp-a properties answer is dropped too: the block is comp-b's.
        await w.findComponent(NCollapse).vm.$emit('update:expandedNames', ['why-not'])
        await flushPromises()
        expect(w.find('[data-testid="why-not-properties"]').text()).toBe(T.NO_PROPERTIES)
    })
})
