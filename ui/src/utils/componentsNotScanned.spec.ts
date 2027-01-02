import { describe, expect, it, vi } from 'vitest'
import { validate } from 'graphql'
import {
    loadOrgComponentsNotScanned, notScannedLists, notScannedTitle, ORG_COMPONENTS_NOT_SCANNED_QUERY, orgNotScannedText, releaseNotScannedNote,
    type ComponentNotScanned, type ComponentsNotScannedOfStatus
} from './componentsNotScanned'
import { formatInstant } from './artifactScanStatus'
import { proSchema } from './schemaDriftSupport'

const SINCE = '2026-12-20T10:00:00Z'
const READ = '2026-12-01T08:00:00Z'
const AGAIN = '2026-12-24T09:00:00Z'

function entry (over: Partial<ComponentNotScanned> = {}): ComponentNotScanned {
    return {
        purl: 'pkg:npm/example-a@1.0.0', part: 'PACKAGE', cpe: null, reason: 'RUN_NOT_COMPLETED', since: SINCE, lastRead: null,
        readFromFormerTarget: false, serverVersion: null, triedAgainSince: null, ...over
    }
}
const whole = (entries: ComponentNotScanned[], over: ComponentsNotScannedOfStatus = {}) =>
    notScannedLists({ componentsNotScannedCount: entries.length, componentsPartlyLookedUpCount: 0, componentsNotScannedTruncated: false, componentsNotScanned: entries, ...over })
const partly = (entries: ComponentNotScanned[], over: ComponentsNotScannedOfStatus = {}) =>
    whole(entries, { componentsNotScannedCount: 0, componentsPartlyLookedUpCount: entries.length, ...over })

describe('the lists of an SBOM', () => {
    it('is empty without components, and from a backend that does not say it', () => {
        expect(whole([])).toEqual([])
        expect(notScannedLists({})).toEqual([])
    })

    it('has a list for each count that is not 0', () => {
        expect(whole([entry()]).map(l => l.title)).toEqual(['Components not scanned by Dependency-Track: 1'])
        expect(partly([entry({ part: 'LICENSE' })]).map(l => l.title)).toEqual(['Components looked up without part of their data: 1'])
        const both = whole([entry(), entry({ part: 'LICENSE' })], { componentsNotScannedCount: 1, componentsPartlyLookedUpCount: 1 })
        expect(both.map(l => [l.id, l.rows.length])).toEqual([['not-scanned', 1], ['partly-looked-up', 1]])
    })

    it('says when a list is cut off', () => {
        const fifty = Array.from({ length: 50 }, (_, i) => entry({ purl: `pkg:npm/example-${i}@1.0.0` }))
        const [list, second] = whole(fifty, { componentsNotScannedCount: 51, componentsPartlyLookedUpCount: 2, componentsNotScannedTruncated: true })
        expect(list.title).toBe('Components not scanned by Dependency-Track: 51')
        expect(list.rows).toHaveLength(50)
        expect(list.cutOff).toBe('Showing 50 of 51.')
        expect(second.rows).toEqual([])
        expect(second.cutOff).toBe('They are not listed, because the list above is long.')
        // what it means is said although no entry names a part
        expect(second.intro.join(' ')).toMatch(/CPE that is not sent.*license that is not sent/)
        expect(whole([entry()])[0].cutOff).toBeNull()
        const parts = Array.from({ length: 49 }, () => entry({ part: 'LICENSE' }))
        const cut = whole([entry(), ...parts], { componentsNotScannedCount: 1, componentsPartlyLookedUpCount: 60, componentsNotScannedTruncated: true })
        expect(cut.map(l => l.cutOff)).toEqual([null, 'This list is not complete.'])
    })

    it.each([
        ['RUN_NOT_COMPLETED', null, 'Dependency-Track did not finish processing an SBOM with it, and finished one without it.'],
        ['RUN_NOT_COMPLETED', '5.2.3', 'Dependency-Track 5.2.3 did not finish processing an SBOM with it, and finished one without it.'],
        ['SBOM_REFUSED', null, 'Dependency-Track refused an SBOM with it, and took one without it.'],
        ['RULES_NOT_EVALUATED', null, 'Dependency-Track could not evaluate the package rules with it.'],
        ['CPE_WITHOUT_PRODUCT', null, 'The CPE names no product.'],
        ['LICENSE_EXPRESSION_LIMIT', null, 'The license expression is longer, or nested deeper, than what ReARM sends.'],
        ['LICENSE_TOO_LARGE', null, 'The licenses take more room than what ReARM sends for one component.'],
        ['NEW_REASON', null, 'This page does not describe the reason (NEW_REASON).']
    ])('gives the reason %s (server %s)', (reason, serverVersion, text) => {
        expect(whole([entry({ reason, serverVersion })])[0].rows[0].reason).toBe(text)
    })

    it('says since when a component is not sent and what its findings are', () => {
        const dates = (over: Partial<ComponentNotScanned>) => whole([entry(over)])[0].rows[0].dates
        const since = `Not sent since ${formatInstant(SINCE)}.`
        expect(dates({})).toBe(`${since} No scan of it is known. If findings of it are shown, they are not updated.`)
        expect(dates({ lastRead: READ })).toBe(`${since} Findings as of ${formatInstant(READ)}, not updated since.`)
        expect(dates({ triedAgainSince: AGAIN })).toContain(` Sent again since ${formatInstant(AGAIN)}; until a scan with it is complete it stays in this list.`)
    })

    it('gives no date of a read from a former Dependency-Track', () => {
        const row = whole([entry({ lastRead: READ, readFromFormerTarget: true })])[0].rows[0]
        expect(row.dates).toContain('Its findings are from before the organization changed its Dependency-Track and are not updated since.')
        expect(row.dates).not.toContain(formatInstant(READ))
        const part = partly([entry({ part: 'CPE', cpe: 'cpe:2.3:a:x:y:1', lastRead: READ, readFromFormerTarget: true })])[0].rows[0]
        expect(part.dates).toContain('Last looked up with it before the organization changed its Dependency-Track.')
        expect(part.dates).not.toContain(formatInstant(READ))
    })

    it('says what is not sent of a component', () => {
        const row = (over: Partial<ComponentNotScanned>) => partly([entry(over)])[0].rows[0]
        expect(row({ part: 'CPE', cpe: 'cpe:2.3:a:x:y:1' }).what).toBe('CPE not sent: cpe:2.3:a:x:y:1')
        expect(row({ part: 'CPE', purl: 'cpe:2.3:a:x:*', cpe: 'cpe:2.3:a:x:*' }).what).toBe('This CPE is not sent.')
        expect(row({ part: 'CPE' }).what).toBe('A CPE of it is not sent.')
        expect(row({ part: 'LICENSE' }).what).toBe('Its license is not sent as the SBOM states it.')
        expect(row({ part: 'NEW' }).what).toBe('A part of it is not sent (NEW).')
        expect(row({ part: 'CPE', lastRead: READ }).dates).toContain(`Last looked up with it on ${formatInstant(READ)}.`)
        expect(row({ part: 'CPE' }).dates).toContain('No scan with it is known.')
        expect(whole([entry()])[0].rows[0].what).toBe('')
    })

    it('says what ends it, for components that are not sent', () => {
        const text = whole([entry()])[0].outro.join(' ')
        expect(text).toContain('ReARM tries each of these one more time by itself, on a later day.')
        expect(text).toContain('an update of Dependency-Track, a move to another one, a change of the license policy or the package rules of an internal '
            + 'Dependency-Track, or when an administrator of the organization uses Synchronize')
        expect(text).toContain('corrected package URL or CPE')
        expect(text).not.toContain('without a date')
    })

    it('says that an entry without a date is not tried again', () => {
        const noProduct = (i: number) => entry({ purl: `cpe:2.3:a:x${i}:*`, reason: 'CPE_WITHOUT_PRODUCT', since: null })
        const textOf = (entries: ComponentNotScanned[], over = {}) => whole(entries, over)[0].outro.join(' ')
        const alone = textOf([noProduct(1), noProduct(2)])
        expect(alone).toContain('An entry without a date is not tried again.')
        expect(alone).not.toMatch(/one more time|Synchronize/)
        expect(alone).toContain('corrected package URL or CPE')
        const both = textOf([entry(), noProduct(1)])
        expect(both).toContain('ReARM tries each entry with a date one more time by itself, on a later day. After that it is tried again only after')
        expect(both).toContain('An entry without a date is not tried again.')
        // what is cut off can be of the other kind
        expect(textOf([noProduct(1)], { componentsNotScannedCount: 60, componentsNotScannedTruncated: true })).toBe(both)
    })

    it('says of a part only what is true for it', () => {
        const textOf = (...entries: ComponentNotScanned[]) => { const [l] = partly(entries); return [...l.intro, ...l.outro].join(' ') }
        const cpe = textOf(entry({ part: 'CPE', cpe: 'cpe:2.3:a:x:y:1' }))
        expect(cpe).toContain('What only a CPE that is not sent would find is missing.')
        expect(cpe).toContain('vulnerabilities of its component are added and none is removed')
        expect(cpe).toContain('one more time by itself')
        expect(cpe).toContain('A corrected SBOM does not end an entry about a CPE')
        expect(cpe).not.toMatch(/license that is not sent|corrected package URL/)
        // such an entry has no date, and nothing tries it again
        const noProduct = textOf(entry({ part: 'CPE', cpe: 'cpe:2.3:a:x:*', reason: 'CPE_WITHOUT_PRODUCT', since: null }))
        expect(noProduct).not.toMatch(/one more time|none is removed/)
        const license = textOf(entry({ part: 'LICENSE', reason: 'LICENSE_TOO_LARGE', since: null }))
        expect(license).toContain('License policies of Dependency-Track see a license that is not sent only as a text, or not at all.')
        expect(license).not.toMatch(/CPE|one more time/)
        expect(textOf(entry({ part: 'LICENSE' }), entry({ part: 'LICENSE', since: null }))).toContain('An entry without a date is not tried again.')
    })
})

describe('the pill and the note', () => {
    it('says nothing without components that were not scanned', () => {
        expect(notScannedTitle(null)).toBe('')
        expect(notScannedTitle({ notScanned: 0, partlyLookedUp: 0 })).toBe('')
        expect(releaseNotScannedNote({ metrics: {} })).toBeNull()
        expect(releaseNotScannedNote({ metrics: { componentsNotScanned: null } })).toBeNull()
        // such a release reads as scanned
        expect(releaseNotScannedNote({ metrics: { componentsNotScanned: { notScanned: 0, partlyLookedUp: 3 } } })).toBeNull()
        expect(releaseNotScannedNote(undefined)).toBeNull()
    })

    it('names both numbers in the title of an SBOM', () => {
        expect(notScannedTitle({ notScanned: 1, partlyLookedUp: 0 }))
            .toBe('1 component of this SBOM is not sent to Dependency-Track, so findings of it can be missing. The scan status lists them.')
        expect(notScannedTitle({ notScanned: 2, partlyLookedUp: 1 })).toBe('2 components of this SBOM are not sent to Dependency-Track, so findings of '
            + 'them can be missing. 1 component was looked up without part of its data. The scan status lists them.')
        expect(notScannedTitle({ notScanned: 0, partlyLookedUp: 2 })).toBe('2 components were looked up without part of their data. The scan status lists them.')
    })

    it('says what a release and a product add up', () => {
        const release = (type: string, n = 2, partlyLookedUp = 0) => ({ componentDetails: { type }, metrics: { componentsNotScanned: { notScanned: n, partlyLookedUp } } })
        expect(releaseNotScannedNote(release('COMPONENT'))!.label).toBe('2 components not scanned')
        expect(releaseNotScannedNote(release('COMPONENT', 1))!.label).toBe('1 component not scanned')
        expect(releaseNotScannedNote(release('COMPONENT'))!.title).toContain('added up over the SBOMs of this release')
        expect(releaseNotScannedNote(release('PRODUCT'))!.title).toContain('added up over the releases of this product')
        expect(releaseNotScannedNote(release('PRODUCT', 1, 4))!.title).toContain('4 components were looked up without part of their data.')
    })
})

describe('the numbers of an organization', () => {
    it('says them with the oldest date, and nothing without any', () => {
        expect(orgNotScannedText(undefined)).toBe('')
        expect(orgNotScannedText({ notScanned: 0, partlyLookedUp: 0, oldest: null })).toBe('')
        const text = orgNotScannedText({ notScanned: 3, partlyLookedUp: 1, oldest: SINCE })
        expect(text).toContain('3 components of this organization are not scanned by Dependency-Track. 1 component is looked up without part of its data.')
        expect(text).toContain(`The first of them since ${formatInstant(SINCE)}.`)
        expect(text).toContain('"Synchronize D-Track Projects" tries them again.')
        expect(text).toContain('CPEs that name no product and licenses above the limits are not counted here.')
        expect(orgNotScannedText({ notScanned: 0, partlyLookedUp: 2, oldest: null })).toMatch(/^2 components of this organization are looked up without part of their data\./)
        expect(orgNotScannedText({ notScanned: 1, partlyLookedUp: 0, oldest: null })).toMatch(/^1 component of this organization is not scanned by Dependency-Track\. The scan status/)
    })

    it('loads them, and answers nothing for a backend without them', async () => {
        const answer = { notScanned: 1, partlyLookedUp: 0, oldest: SINCE }
        const query = vi.fn().mockResolvedValue({ data: { dependencyTrackComponentsNotScanned: answer } })
        expect(await loadOrgComponentsNotScanned({ query }, 'o1')).toEqual(answer)
        expect(query.mock.calls[0][0]).toMatchObject({ variables: { org: 'o1' }, fetchPolicy: 'no-cache' })
        const drift = { errors: [{ message: 'Field is undefined', extensions: { classification: 'ValidationError' } }] }
        expect(await loadOrgComponentsNotScanned({ query: vi.fn().mockRejectedValue(drift) }, 'o1')).toBeUndefined()
        await expect(loadOrgComponentsNotScanned({ query: vi.fn().mockRejectedValue(new Error('boom')) }, 'o1')).rejects.toThrow('boom')
    })

    it.runIf(proSchema)('sends a document that is valid against the Pro schema', () => {
        expect(validate(proSchema!, ORG_COMPONENTS_NOT_SCANNED_QUERY)).toEqual([])
    })
})
