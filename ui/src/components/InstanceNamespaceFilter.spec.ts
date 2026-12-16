// @vitest-environment happy-dom
//
// TPF-326: the one namespace filter of the instance view. n-dropdown is stubbed by a component that
// records its options and renders only its default slot, so every text in the mount is the control's own.
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { mount } from '@vue/test-utils'

vi.mock('naive-ui', async (orig) => ({
    ...(await orig() as any),
    NDropdown: defineComponent({
        name: 'NDropdown',
        props: ['options', 'trigger'],
        emits: ['select'],
        setup: (_props, { slots }) => () => h('span', { class: 'dropdown-stub' }, slots.default?.())
    })
}))
const { default: InstanceNamespaceFilter } = await import('./InstanceNamespaceFilter.vue')

const OPTIONS = [
    { key: 'ALL', label: 'All namespaces' },
    { key: 'default', label: 'default' },
    { key: 'a', label: 'a' }
]

describe('InstanceNamespaceFilter (TPF-326)', () => {
    it('T-3105 draws the label and the selection, offers the options and emits the choice once', async () => {
        const wrapper = mount(InstanceNamespaceFilter, { props: { options: OPTIONS, selected: '' } })
        expect(wrapper.findAll('[data-testid="instance-namespace-filter"]')).toHaveLength(1)
        const value = () => wrapper.get('[data-testid="instance-namespace-filter-value"]').text()
        expect(value()).toBe('All namespaces')
        expect(wrapper.text()).toContain('Filter By Namespace:')

        const dropdown = wrapper.findComponent({ name: 'NDropdown' })
        expect(dropdown.exists()).toBe(true)
        expect(dropdown.props('options')).toEqual(OPTIONS)
        expect(dropdown.props('trigger')).toBe('hover')
        expect(wrapper.text()).not.toContain('default')

        dropdown.vm.$emit('select', 'a', OPTIONS[2])
        expect(wrapper.emitted('update:selected')).toEqual([['a']])
        expect(value()).toBe('All namespaces')

        await wrapper.setProps({ selected: 'a' })
        expect(value()).toBe('a')

        await wrapper.setProps({ selected: 'ALL' })
        expect(value()).toBe('All namespaces')
    })
})
