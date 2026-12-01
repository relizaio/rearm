// @vitest-environment happy-dom
//
// FDAW-171 T-9: the ecosystem field offers the purl types present, stores a typed value normalised, shows the
// namespace select for By namespace, and says nothing while the rows are not known.
import { describe, expect, it } from 'vitest'
import { reactive } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NSelect } from 'naive-ui'
import BulkEcosystemFields from './BulkEcosystemFields.vue'
import type { BulkSelectorChoice } from '@/utils/bulkSelectorForm'
import { purlParts } from '@/utils/bulkNeeds'
import type { NeedsRow } from '@/utils/bulkNeeds'

const row = (key: string): NeedsRow => ({ key, name: key, version: '1', type: purlParts(key)!.type,
    namespace: purlParts(key)!.namespace })
const ROWS = [row('pkg:npm/a@1'), row('pkg:npm/%40angular/core@1'), row('pkg:deb/debian/c@1'),
    row('pkg:deb/ubuntu/d@1'), row('pkg:deb/debian/e@1')]

function mountWith (choice: BulkSelectorChoice, rows: NeedsRow[] | null) {
    return mount(BulkEcosystemFields, { props: { choice, rows, where: 'release' } })
}
const selects = (w: any) => w.findAllComponents(NSelect)

describe('BulkEcosystemFields (FDAW-171 T-9)', () => {
    it('is not shown for Shown components', () => {
        const w = mountWith(reactive({ form: 'EXPLICIT', type: '', namespace: '', scope: 'RELEASE' }), ROWS)
        expect(w.find('[data-testid="bulk-ecosystem-fields"]').exists()).toBe(false)
    })

    it('offers the types present with counts, labelled', () => {
        const w = mountWith(reactive({ form: 'TYPE', type: '', namespace: '', scope: 'RELEASE' }), ROWS)
        expect(w.text()).toContain('Ecosystem (purl type)')
        expect(w.text()).toContain('Not the supplier.')
        expect(selects(w)).toHaveLength(1)
        expect(selects(w)[0].props('options')).toEqual([{ label: 'deb (3)', value: 'deb' }, { label: 'npm (2)', value: 'npm' }])
        expect(selects(w)[0].props('placeholder')).toBe('Choose an ecosystem')
    })

    it('stores a typed " NPM " as npm', async () => {
        const choice = reactive<BulkSelectorChoice>({ form: 'TYPE', type: '', namespace: '', scope: 'RELEASE' })
        const w = mountWith(choice, ROWS)
        selects(w)[0].vm.$emit('update:value', ' NPM ')
        await flushPromises()
        expect(choice.type).toBe('npm')
        expect(w.find('[data-testid="bulk-ecosystem-unknown"]').exists()).toBe(false)
    })

    it('an absent ecosystem says so', async () => {
        const choice = reactive<BulkSelectorChoice>({ form: 'TYPE', type: 'acme', namespace: '', scope: 'RELEASE' })
        const w = mountWith(choice, ROWS)
        expect(w.find('[data-testid="bulk-ecosystem-unknown"]').text())
            .toBe('No component in this release has the ecosystem "acme". Ecosystems here: deb, npm.')
    })

    it('NAMESPACE shows the namespace select with that type\'s namespaces', () => {
        const w = mountWith(reactive({ form: 'NAMESPACE', type: 'deb', namespace: '', scope: 'RELEASE' }), ROWS)
        expect(selects(w)).toHaveLength(2)
        expect(w.find('[data-testid="bulk-namespace"]').exists()).toBe(true)
        expect(selects(w)[1].props('options')).toEqual([{ label: 'debian (2)', value: 'debian' },
            { label: 'ubuntu (1)', value: 'ubuntu' }])
    })

    it('rows null: no options and no unknown text', () => {
        const w = mountWith(reactive({ form: 'TYPE', type: 'acme', namespace: '', scope: 'RELEASE' }), null)
        expect(selects(w)[0].props('options')).toEqual([])
        expect(w.find('[data-testid="bulk-ecosystem-unknown"]').exists()).toBe(false)
    })
})
