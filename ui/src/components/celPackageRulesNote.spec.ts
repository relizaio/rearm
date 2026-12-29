// @vitest-environment happy-dom
//
// The help of the expression builder says where rules about single packages are written, only where the edition has them.
import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))

const store = (await import('@/store')).default.store
const { default: CelExpressionBuilder } = await import('./CelExpressionBuilder.vue')
const { NPopover } = await import('naive-ui')

afterEach(() => { document.body.innerHTML = '' })

async function note (user: any) {
    store.commit('SET_MY_USER', user)
    const w = mount(CelExpressionBuilder, { props: { approvalEntryOptions: [], modelValue: 'release.criticalVulns == 0', celOnly: true },
        global: { plugins: [store] }, attachTo: document.body })
    await flushPromises()
    for (const p of w.findAllComponents(NPopover)) (p.vm as any).setShow(true)
    await flushPromises()
    expect(document.body.textContent).toContain('Examples:')
    const text = document.body.querySelector('[data-testid="cel-package-rules"]')?.textContent
    w.unmount()
    return text
}

describe('the expression help', () => {
    it('points to the package rules on an edition that has them', async () => {
        expect(await note({ uuid: 'u', installationType: 'MANAGED_SERVICE' })).toContain('Rules about single packages are written as '
            + 'Dependency-Track package rules, by an administrator of an organization that uses an internal Dependency-Track, on its '
            + 'Integrations page, or by a global administrator in System Settings.')
        expect(await note({ uuid: 'u', installationType: 'OSS' })).toBeUndefined()
    })
})
