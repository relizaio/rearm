import { describe, expect, it, vi } from 'vitest'
import { print } from 'graphql'
import {
    BULK_NEEDS_PAGE_QUERY, HASH_PUBLISHING_ECOSYSTEMS, NEEDS_LIST_MAX, NEEDS_NAMESPACE_PENDING_TEXT,
    NEEDS_SELECTOR_PENDING_TEXT, ecosystemHashHint, ecosystemOptions,
    endOfSupportNeedRows, hashPublishingCounts, levelNeedRows, loadReleaseNeeds, matchingRows, namespaceOptions,
    needsShownNote, needsSummary, normalizeEcosystem, otherSupportNeedLine, purlParts, supportSweepKind,
    unknownEcosystemText,
} from './bulkNeeds'
import type { NeedsRow, ReleaseNeedsRow } from './bulkNeeds'
import type { BulkSelectorChoice } from './bulkSelectorForm'
import { emptySupplierSelectorChoice } from './bulkSelectorForm'
import { bulkSupportVariables, emptyBulkForm } from './useBulkAttest'
import type { BulkAttestInput } from './useBulkAttest'

// FDAW-171 T-1 to T-6: the rules of the needs lists, the ecosystem options and the hints.

const row = (key: string, name = key, version = '1'): NeedsRow => {
    const p = purlParts(key)
    return { key, name, version, type: p?.type ?? null, namespace: p?.namespace ?? null }
}
const explicit: BulkSelectorChoice = { form: 'EXPLICIT', type: '', namespace: '', scope: 'RELEASE' }
const byType = (type: string): BulkSelectorChoice => ({ form: 'TYPE', type, namespace: '', scope: 'RELEASE' })
const byNs = (type: string, namespace: string): BulkSelectorChoice => ({ form: 'NAMESPACE', type, namespace, scope: 'RELEASE' })

describe('purlParts (T-1)', () => {
    it.each([
        ['pkg:npm/left-pad@1.3.0', { type: 'npm', namespace: null }],
        ['pkg:npm/%40angular/core@17.0.0', { type: 'npm', namespace: '@angular' }],
        ['pkg:maven/org.apache/commons-lang3@3.14.0?type=jar', { type: 'maven', namespace: 'org.apache' }],
        ['pkg:deb/debian/libc6@2.36?arch=amd64', { type: 'deb', namespace: 'debian' }],
        ['pkg:golang/github.com/a/b@v1#sub', { type: 'golang', namespace: 'github.com/a' }],
        ['PKG:NPM/x@1', { type: 'npm', namespace: null }],
        ['pkg:generic/a+b/x@1', { type: 'generic', namespace: 'a+b' }],
    ])('%s', (purl, expected) => {
        expect(purlParts(purl)).toEqual(expected)
    })

    it.each(['not-a-purl', '', null, undefined, 'pkg:npm/%zz/x@1'])('%s is not a purl', (purl) => {
        expect(purlParts(purl as any)).toBeNull()
    })
})

describe('ecosystem options and matching (T-2)', () => {
    const rows = [row('pkg:npm/a@1'), row('pkg:deb/debian/b@1'), row('pkg:npm/%40x/c@1'), row('pkg:deb/ubuntu/d@1'),
        row('pkg:apk/alpine/e@1'), row('pkg:deb/debian/f@1'), row('not-a-purl')]

    it('counts, orders by count then type, labels with the count', () => {
        expect(ecosystemOptions(rows)).toEqual([
            { label: 'deb (3)', value: 'deb' }, { label: 'npm (2)', value: 'npm' }, { label: 'apk (1)', value: 'apk' }])
    })

    it('namespaceOptions lists the namespaces of one type', () => {
        expect(namespaceOptions(rows, 'deb')).toEqual([
            { label: 'debian (2)', value: 'debian' }, { label: 'ubuntu (1)', value: 'ubuntu' }])
        expect(namespaceOptions(rows, 'npm')).toEqual([{ label: '@x (1)', value: '@x' }])
    })

    it('matchingRows: TYPE, NAMESPACE decoded equality, EXPLICIT all, a null-type row never matches', () => {
        expect(matchingRows(rows, byType('deb')).map(r => r.key))
            .toEqual(['pkg:deb/debian/b@1', 'pkg:deb/ubuntu/d@1', 'pkg:deb/debian/f@1'])
        expect(matchingRows(rows, byNs('npm', '@x')).map(r => r.key)).toEqual(['pkg:npm/%40x/c@1'])
        expect(matchingRows(rows, byNs('deb', 'debian'))).toHaveLength(2)
        expect(matchingRows(rows, explicit)).toHaveLength(rows.length)
        expect(matchingRows([row('not-a-purl')], byType(''))).toHaveLength(0)
    })

    it('normalizeEcosystem trims and lower-cases', () => {
        expect(normalizeEcosystem(' NPM ')).toBe('npm')
    })
})

describe('unknownEcosystemText (T-3)', () => {
    const present = [{ label: 'npm (2)', value: 'npm' }, { label: 'maven (1)', value: 'maven' }]

    it('null while empty, invalid or present', () => {
        expect(unknownEcosystemText(byType(''), present, 'release')).toBeNull()
        expect(unknownEcosystemText(byType('Acme Corp'), present, 'release')).toBeNull()
        expect(unknownEcosystemText(byType('acme corp'), present, 'release')).toBeNull()
        expect(unknownEcosystemText(byType('npm'), present, 'release')).toBeNull()
    })

    it('an absent type names the ecosystems present, in both wordings', () => {
        expect(unknownEcosystemText(byType('acme'), present, 'release'))
            .toBe('No component in this release has the ecosystem "acme". Ecosystems here: npm, maven.')
        expect(unknownEcosystemText(byType('acme'), present, 'releaseSbom'))
            .toBe('No component without a hash in this release SBOM has the ecosystem "acme". Ecosystems here: npm, maven.')
    })

    it('an empty list says none', () => {
        expect(unknownEcosystemText(byType('deb'), [], 'release'))
            .toBe('No component in this release has the ecosystem "deb". Ecosystems here: none.')
    })

    it('NAMESPACE with an absent namespace names type/namespace and that type\'s namespaces', () => {
        const ns = [{ label: '@angular (2)', value: '@angular' }]
        expect(unknownEcosystemText(byNs('npm', 'acme'), present, 'release', ns))
            .toBe('No component in this release has the ecosystem "npm/acme". Ecosystems here: @angular.')
        expect(unknownEcosystemText(byNs('npm', '@angular'), present, 'release', ns)).toBeNull()
    })
})

describe('needsSummary and otherSupportNeedLine (T-4)', () => {
    const three = [row('pkg:npm/a@1'), row('pkg:npm/b@1'), row('pkg:deb/debian/c@1')]
    it.each([
        ['support', 'No component in this release needs a support attestation',
            '1 component in this release has no support attestation yet',
            '3 components in this release have no support attestation yet'],
        ['endOfSupport', 'Every component in this release has an end-of-support date or reason',
            '1 component in this release has no end-of-support date or reason',
            '3 components in this release have no end-of-support date or reason'],
        ['supplier', 'No component in this release needs a supplier',
            '1 component in this release has no supplier recorded in ReARM',
            '3 components in this release have no supplier recorded in ReARM'],
        ['hashes', 'Every component of this release SBOM has a hash or a justification',
            '1 component in this release SBOM has no hash and no justification',
            '3 components in this release SBOM have no hash and no justification'],
    ] as const)('%s headings at 0, 1 and 3', (half, zero, one, many) => {
        expect(needsSummary([], [], half, explicit).heading).toBe(zero)
        expect(needsSummary(three.slice(0, 1), three.slice(0, 1), half, explicit).heading).toBe(one)
        expect(needsSummary(three, three, half, explicit).heading).toBe(many)
    })

    it('the selector clause names a part of n', () => {
        const s = needsSummary(three, matchingRows(three, byType('npm')), 'support', byType('npm'))
        expect(s.heading).toBe('3 components in this release have no support attestation yet; 2 of them match npm')
        expect(s.shown).toHaveLength(2)
        expect(s.pending).toBeNull()
    })

    it('shown is capped with more; EXPLICIT lists all', () => {
        const many = Array.from({ length: NEEDS_LIST_MAX + 7 }, (_, i) => row(`pkg:npm/p${i}@1`))
        const s = needsSummary(many, [], 'supplier', explicit)
        expect(s.shown).toHaveLength(NEEDS_LIST_MAX)
        expect(s.more).toBe(7)
        expect(s.shown[0].key).toBe('pkg:npm/p0@1')
        expect(s.pending).toBeNull()
    })

    it('otherSupportNeedLine: both sentences, null when the other count is 0', () => {
        expect(otherSupportNeedLine('LEVEL', 4, 3)).toBe('3 components in this release have no end-of-support date or'
            + ' reason. To give a reason for all of them, choose End of support: Justified unknown and leave Level of'
            + ' support, Whose component is it? and Justification empty; that sweep also reaches components that'
            + ' already hold a level.')
        expect(otherSupportNeedLine('END_OF_SUPPORT', 5, 3)).toBe('5 components in this release have no support'
            + ' attestation yet. A sweep with only an end-of-support reason does not give them one.')
        expect(otherSupportNeedLine('LEVEL', 4, 0)).toBeNull()
        expect(otherSupportNeedLine('END_OF_SUPPORT', 0, 3)).toBeNull()
    })
})

describe('needsSummary with an incomplete selector (T-4, round 3, tester T-1)', () => {
    const three = [row('pkg:npm/a@1'), row('pkg:npm/b@1'), row('pkg:deb/debian/c@1')]
    const bare = '3 components in this release have no supplier recorded in ReARM'
    const selectorPending = 'Choose an ecosystem above to see which of them match.'
    const namespacePending = 'Choose an ecosystem and a namespace above to see which of them match.'

    it('the pending texts are the design\'s', () => {
        expect(NEEDS_SELECTOR_PENDING_TEXT).toBe(selectorPending)
        expect(NEEDS_NAMESPACE_PENDING_TEXT).toBe(namespacePending)
    })

    it('the Supplier half on open (empty ecosystem): no clause, every row, the pending line', () => {
        const choice = emptySupplierSelectorChoice()
        const s = needsSummary(three, matchingRows(three, choice), 'supplier', choice)
        expect(s.heading).toBe(bare)
        expect(s.heading).not.toContain(';')
        expect(s.heading).not.toMatch(/match ?$/)
        expect(s.shown).toHaveLength(3)
        expect(s.more).toBe(0)
        expect(s.pending).toBe(selectorPending)
    })

    it('an invalid typed ecosystem is the same', () => {
        const s = needsSummary(three, matchingRows(three, byType('acme corp')), 'supplier', byType('acme corp'))
        expect(s.heading).toBe(bare)
        expect(s.shown).toHaveLength(3)
        expect(s.pending).toBe(selectorPending)
    })

    it.each([['npm', ''], ['', '']])('By namespace with type %j and namespace %j: no clause, the namespace line',
        (type, ns) => {
            const s = needsSummary(three, matchingRows(three, byNs(type, ns)), 'supplier', byNs(type, ns))
            expect(s.heading).toBe(bare)
            expect(s.heading).not.toContain('match /')
            expect(s.heading).not.toContain('match npm/')
            expect(s.shown).toHaveLength(3)
            expect(s.pending).toBe(namespacePending)
        })

    it('a complete selector: the clause, the matched rows, no pending line', () => {
        const s = needsSummary(three, matchingRows(three, byType('npm')), 'supplier', byType('npm'))
        expect(s.heading).toBe(`${bare}; 2 of them match npm`)
        expect(s.shown.map(r => r.key)).toEqual(['pkg:npm/a@1', 'pkg:npm/b@1'])
        expect(s.pending).toBeNull()
    })

    it('a complete selector that matches nothing keeps 0 of them match', () => {
        const s = needsSummary(three, matchingRows(three, byType('acme')), 'supplier', byType('acme'))
        expect(s.heading).toBe(`${bare}; 0 of them match acme`)
        expect(s.shown).toHaveLength(0)
        expect(s.pending).toBeNull()
    })

    it('an incomplete selector with 0 rows: the zero heading, no pending line', () => {
        const choice = emptySupplierSelectorChoice()
        const s = needsSummary([], [], 'supplier', choice)
        expect(s.heading).toBe('No component in this release needs a supplier')
        expect(s.pending).toBeNull()
    })

    it('the pending line caps the full list at NEEDS_LIST_MAX', () => {
        const many = Array.from({ length: NEEDS_LIST_MAX + 3 }, (_, i) => row(`pkg:npm/p${i}@1`))
        const s = needsSummary(many, [], 'hashes', byType(''))
        expect(s.shown).toHaveLength(NEEDS_LIST_MAX)
        expect(s.more).toBe(3)
        expect(s.pending).toBe(selectorPending)
    })
})

describe('supportSweepKind over bulkSupportVariables (T-4a)', () => {
    const kind = (patch: Partial<BulkAttestInput>) => supportSweepKind(bulkSupportVariables({ ...emptyBulkForm(), ...patch }))
    const unknownOnly: Partial<BulkAttestInput> =
        { endOfSupportMode: 'UNKNOWN', endOfSupportUnknownCode: 'COMMUNITY_PROJECT', reason: 'sweep' }

    it('the empty form is LEVEL', () => { expect(kind({})).toBe('LEVEL') })
    it('a justified unknown with a code and a reason only is END_OF_SUPPORT', () => {
        expect(kind(unknownOnly)).toBe('END_OF_SUPPORT')
    })
    it.each([
        ['a level', { levelOfSupport: 'ACTIVELY_MAINTAINED' }],
        ['a party', { party: 'THIRD_PARTY' }],
        ['a justification', { justification: 'checked' }],
    ] as const)('the same plus %s is LEVEL', (_n, extra) => {
        expect(kind({ ...unknownOnly, ...extra } as any)).toBe('LEVEL')
    })
    it('Date mode with an end-of-support date is LEVEL', () => {
        expect(kind({ endOfSupportMode: 'DATE', endOfSupportDate: '2030-01-01', reason: 'x' })).toBe('LEVEL')
    })
    it('Justified unknown mode with no code is LEVEL', () => {
        expect(kind({ endOfSupportMode: 'UNKNOWN', endOfSupportUnknownCode: null, reason: 'x' })).toBe('LEVEL')
    })
})

describe('the support needs sets (T-4b)', () => {
    const r = (uuid: string, hasEndOfSupport: boolean): ReleaseNeedsRow =>
        ({ ...row(`pkg:npm/${uuid}@1`), uuid, hasSupplier: false, hasEndOfSupport })
    const attestedNoEos = r('a', false)
    const unattestedWithDate = r('b', true)
    const attestedReasonOnly = r('c', true)
    const rows = [attestedNoEos, unattestedWithDate, attestedReasonOnly]
    const unattested = new Set(['b'])

    it('an attested row without an end of support is in END_OF_SUPPORT, not LEVEL', () => {
        expect(endOfSupportNeedRows(rows)).toContain(attestedNoEos)
        expect(levelNeedRows(rows, unattested)).not.toContain(attestedNoEos)
    })
    it('an unattested row with a date is in LEVEL, not END_OF_SUPPORT', () => {
        expect(levelNeedRows(rows, unattested)).toContain(unattestedWithDate)
        expect(endOfSupportNeedRows(rows)).not.toContain(unattestedWithDate)
    })
    it('an attested row with only a reason is in neither', () => {
        expect(levelNeedRows(rows, unattested)).not.toContain(attestedReasonOnly)
        expect(endOfSupportNeedRows(rows)).not.toContain(attestedReasonOnly)
    })
})

describe('hash-publishing hint (T-5)', () => {
    it('the list is exactly the seven ecosystems', () => {
        expect([...HASH_PUBLISHING_ECOSYSTEMS]).toEqual(['npm', 'maven', 'pypi', 'nuget', 'gem', 'cargo', 'golang'])
    })
    it('deb-only rows give no hint', () => {
        expect(ecosystemHashHint(hashPublishingCounts([row('pkg:deb/debian/a@1')]))).toBeNull()
    })
    it('npm 4 + maven 2 + deb 1', () => {
        const rows = [...Array.from({ length: 4 }, (_, i) => row(`pkg:npm/n${i}@1`)),
            row('pkg:maven/g/a@1'), row('pkg:maven/g/b@1'), row('pkg:deb/debian/c@1')]
        expect(ecosystemHashHint(hashPublishingCounts(rows))).toBe('npm (4), maven (2): these registries publish a'
            + ' hash for every package file, so the hash can usually be given. Regenerate the SBOM with hashes (most'
            + ' generators have a setting for it) and upload it again; justify only what still has no hash.')
    })
    it('while the package registry lookups are on, one clause names them (FDAW-171 3.6, FDAW-168 3.11)', () => {
        const rows = [row('pkg:npm/n@1')]
        expect(ecosystemHashHint(hashPublishingCounts(rows), true)).toBe('npm (1): these registries publish a hash for'
            + ' every package file, so the hash can usually be given. Regenerate the SBOM with hashes (most generators'
            + ' have a setting for it) and upload it again, or use Look up in package registries below for npm, PyPI'
            + ' and Maven Central; justify only what still has no hash.')
        expect(ecosystemHashHint(hashPublishingCounts(rows), false)).toBe(ecosystemHashHint(hashPublishingCounts(rows)))
        expect(ecosystemHashHint([], true)).toBeNull()
    })
})

describe('loadReleaseNeeds (T-6)', () => {
    const item = (uuid: string, c: Record<string, unknown>) =>
        ({ sbomComponentUuid: uuid, component: { uuid, canonicalPurl: `pkg:npm/${uuid}@1`, name: uuid, version: '1',
            isRoot: false, overlay: null, ruleOverlay: null, endOfSupportDate: null, endOfSupportUnknown: null, ...c } })

    it('walks ALL and UNATTESTED by endCursor, drops roots, reads supplier and end of support', async () => {
        const pages: Record<string, any> = {
            'ALL|': { items: [item('a', { overlay: { supplier: 'Acme' } }), item('root', { isRoot: true })],
                totalCount: 4, endCursor: 'c1', hasMore: true },
            'ALL|c1': { items: [item('b', { ruleOverlay: { supplier: 'Rule' }, endOfSupportDate: '2030-01-01' }),
                item('c', { endOfSupportUnknown: { code: 'OTHER' } }), item('d', { overlay: { supplier: '  ' } })],
                totalCount: 4, endCursor: null, hasMore: false },
            'UNATTESTED|': { items: [item('c', {}), item('root', { isRoot: true })], totalCount: 1, endCursor: null,
                hasMore: false },
        }
        const query = vi.fn(async (opts: any) => ({
            data: { getReleaseSbomComponentsPage: pages[`${opts.variables.attestation}|${opts.variables.after ?? ''}`] } }))
        const needs = await loadReleaseNeeds({ query }, 'rel')
        expect(query.mock.calls.map(c => [c[0].variables.attestation, c[0].variables.after]))
            .toEqual([['ALL', null], ['ALL', 'c1'], ['UNATTESTED', null]])
        expect(query.mock.calls[0][0].variables.limit).toBe(500)
        expect(needs.tooMany).toBe(false)
        expect(needs.rows.map(r => r.uuid)).toEqual(['a', 'b', 'c', 'd'])
        const by = Object.fromEntries(needs.rows.map(r => [r.uuid, r]))
        expect(by.a.hasSupplier).toBe(true)
        expect(by.b.hasSupplier).toBe(true)
        expect(by.c.hasSupplier).toBe(false)
        expect(by.d.hasSupplier).toBe(false)
        expect(by.b.hasEndOfSupport).toBe(true)
        expect(by.c.hasEndOfSupport).toBe(true)
        expect(by.a.hasEndOfSupport).toBe(false)
        expect(by.a.key).toBe('pkg:npm/a@1')
        expect(by.a.type).toBe('npm')
        expect([...needs.unattested]).toEqual(['c'])
    })

    it('the query selects the end-of-support fields and both overlays', () => {
        const text = print(BULK_NEEDS_PAGE_QUERY)
        expect(text).toContain('endOfSupportDate')
        expect(text).toMatch(/endOfSupportUnknown\s*\{\s*code\s*\}/)
        expect(text).toMatch(/ruleOverlay\s*\{\s*supplier\s*\}/)
        expect(text).toMatch(/overlay\s*\{\s*supplier\s*\}/)
    })

    it('a first page above 5000 sets tooMany and fetches nothing more', async () => {
        const query = vi.fn(async () => ({ data: { getReleaseSbomComponentsPage:
            { items: [item('a', {})], totalCount: 5001, endCursor: 'c1', hasMore: true } } }))
        const needs = await loadReleaseNeeds({ query }, 'rel')
        expect(needs.tooMany).toBe(true)
        expect(needs.rows).toEqual([])
        expect(query).toHaveBeenCalledTimes(1)
    })

    it('an empty page with hasMore is an error, not a loop', async () => {
        const query = vi.fn(async () => ({ data: { getReleaseSbomComponentsPage:
            { items: [], totalCount: 3, endCursor: 'c1', hasMore: true } } }))
        await expect(loadReleaseNeeds({ query }, 'rel')).rejects.toThrow(/empty page/)
        expect(query).toHaveBeenCalledTimes(1)
    })
})

// FDAW-22 3.7: under a Gaps group the Shown components note names the group too
describe('needsShownNote', () => {
    it('names the filter, and the group when one is applied', () => {
        expect(needsShownNote('Not disclosed')).toBe('Shown components writes the rows the component table shows under'
            + ' its filter (Not disclosed).')
        expect(needsShownNote('Not disclosed', null)).toBe(needsShownNote('Not disclosed'))
        expect(needsShownNote('Not disclosed', 'Support assessment: none, npm')).toBe('Shown components writes the rows'
            + ' the component table shows under its filter (Not disclosed) and group (Support assessment: none, npm).')
    })
})
