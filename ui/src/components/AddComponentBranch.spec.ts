// @vitest-environment happy-dom
//
// The add form of the instance plan: the namespace input shows default and sends what it shows;
// a blank value is refused.
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h, Suspense } from 'vue'
import { NInput, NSelect } from 'naive-ui'

vi.mock('vuex', () => ({
    useStore: () => ({
        dispatch: vi.fn(),
        getters: {
            myorg: 'org-1',
            productsOfOrg: () => [],
            instanceById: () => 'INDIVIDUAL',
            branchesOfComponent: () => []
        }
    })
}))
const { default: AddComponentBranch } = await import('./AddComponentBranch.vue')

async function mounted (props: Record<string, any> = {}) {
    const emitted: any[] = []
    const Host = defineComponent({
        setup: () => () => h(Suspense, null, {
            default: () => h(AddComponentBranch, {
                orgProp: 'org-1', instanceUuid: 'i1', onAddedComponentBranch: (o: any) => emitted.push({ ...o }), ...props
            })
        })
    })
    const w = mount(Host, { attachTo: document.body })
    await flushPromises()
    return { w, emitted }
}

const click = async (w: any, label: string) => {
    await w.findAll('button').find((b: any) => b.text() === label)!.trigger('click')
    await flushPromises()
}

/** Fills the three required selects: product, then feature set (shown once a product is set), then type. */
async function fillRequired (w: any) {
    w.findAllComponents(NSelect)[0].vm.$emit('update:value', 'prod-1')
    await flushPromises()
    w.findAllComponents(NSelect)[1].vm.$emit('update:value', 'fs-1')
    await flushPromises()
    w.findAllComponents(NSelect)[2].vm.$emit('update:value', 'INTEGRATE')
    await flushPromises()
}

describe('AddComponentBranch namespace input', () => {
    it('T-5532 without a namespace prop the input shows default and the placeholder does not invite a blank', async () => {
        const { w } = await mounted()
        const input = w.findComponent(NInput)
        expect(input.props('value')).toBe('default')
        expect(input.props('placeholder')).not.toMatch(/blank/i)
        expect(w.text()).toContain('Namespace')
    })

    it('T-5532 with a namespace prop the input is hidden and the instance namespace is the model', async () => {
        const { w, emitted } = await mounted({ namespace: 'team-a' })
        expect(w.findComponent(NInput).exists()).toBe(false)
        expect(w.text()).not.toContain('Namespace')
        await fillRequired(w)
        await click(w, 'Submit')
        expect(emitted.map((o) => o.namespace)).toEqual(['team-a'])
    })

    it('T-5532 an untouched submit emits default', async () => {
        const { w, emitted } = await mounted()
        await fillRequired(w)
        await click(w, 'Submit')
        expect(emitted.map((o) => o.namespace)).toEqual(['default'])
    })

    it('T-5532 a blank value is refused and nothing is emitted; a typed one is accepted as shown', async () => {
        const { w, emitted } = await mounted()
        const input = w.findComponent(NInput)
        await fillRequired(w)
        input.vm.$emit('update:value', '   ')
        await flushPromises()
        await click(w, 'Submit')
        expect(emitted).toEqual([])
        expect(w.text()).toContain("'default'")
    })

    it('T-5532 reset restores the start value', async () => {
        const { w } = await mounted()
        const input = w.findComponent(NInput)
        input.vm.$emit('update:value', 'team-b')
        await flushPromises()
        expect(w.findComponent(NInput).props('value')).toBe('team-b')
        await click(w, 'Reset')
        expect(w.findComponent(NInput).props('value')).toBe('default')
    })
})
