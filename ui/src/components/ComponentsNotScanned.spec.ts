// @vitest-environment happy-dom
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import ComponentsNotScanned from './ComponentsNotScanned.vue'

const entry = (over: object = {}) => ({
    purl: 'pkg:npm/example-a@1.0.0', part: 'PACKAGE', cpe: null, reason: 'RUN_NOT_COMPLETED', since: '2026-12-20T10:00:00Z', lastRead: null,
    readFromFormerTarget: false, serverVersion: null, triedAgainSince: null, ...over
})
const show = (status: object) => mount(ComponentsNotScanned, { props: { status } })

describe('ComponentsNotScanned', () => {
    it('shows nothing without components, and for a backend that does not say it', () => {
        expect(show({}).find('section').exists()).toBe(false)
        expect(show({ componentsNotScannedCount: 0, componentsPartlyLookedUpCount: 0, componentsNotScanned: [] }).find('section').exists()).toBe(false)
    })

    it('shows both lists, each with its entries', () => {
        const w = show({
            componentsNotScannedCount: 1, componentsPartlyLookedUpCount: 1, componentsNotScannedTruncated: false,
            componentsNotScanned: [entry(), entry({ purl: 'pkg:npm/example-b@2.0.0', part: 'CPE', cpe: 'cpe:2.3:a:x:y:1' })]
        })
        const first = w.get('[data-testid="artifact-scan-status-not-scanned"]')
        expect(first.text()).toContain('Components not scanned by Dependency-Track: 1')
        expect(first.get('code').text()).toBe('pkg:npm/example-a@1.0.0')
        const second = w.get('[data-testid="artifact-scan-status-partly-looked-up"]')
        expect(second.get('code').text()).toBe('pkg:npm/example-b@2.0.0')
        expect(second.text()).toContain('CPE not sent: cpe:2.3:a:x:y:1')
    })

    it('says that 1 of 51 is left out', () => {
        const w = show({
            componentsNotScannedCount: 51, componentsPartlyLookedUpCount: 0, componentsNotScannedTruncated: true,
            componentsNotScanned: Array.from({ length: 50 }, (_, i) => entry({ purl: `pkg:npm/example-${i}@1.0.0` }))
        })
        expect(w.findAll('li')).toHaveLength(50)
        expect(w.get('[data-testid="artifact-scan-status-not-scanned-cut-off"]').text()).toBe('Showing 50 of 51.')
    })

    it('shows what an SBOM says as text, never as markup', () => {
        const name = 'pkg:npm/<img src=x onerror=alert(1)>@1'
        const w = show({ componentsNotScannedCount: 0, componentsPartlyLookedUpCount: 1, componentsNotScanned: [entry({ purl: name, part: 'CPE', cpe: '<b>cpe</b>' })] })
        expect(w.find('img, b').exists()).toBe(false)
        expect(w.get('code').text()).toBe(name)
        expect(w.text()).toContain('CPE not sent: <b>cpe</b>')
    })
})
