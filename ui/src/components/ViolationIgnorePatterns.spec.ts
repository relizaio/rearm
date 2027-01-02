// @vitest-environment happy-dom
//
// The violation ignore patterns in the organization settings: security and operational ones are edited here; those for
// license violations are entries of the package exclusions, and a save from here leaves them as they are stored.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { NDynamicInput } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
const notify = { success: vi.fn(), error: vi.fn(), warning: vi.fn() }
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('naive-ui', async original => ({ ...await original<any>(), useNotification: () => notify }))
const { default: ViolationIgnorePatterns } = await import('./ViolationIgnorePatterns.vue')

const STORED = { licenseViolationRegexIgnore: ['pkg:npm/l.*'], securityViolationRegexIgnore: ['pkg:npm/s.*'], operationalViolationRegexIgnore: [] as string[] }
async function open (stored: any = STORED) {
    const w = mount(ViolationIgnorePatterns, { props: { org: 'o', stored } })
    await flushPromises()
    return w
}
const lists = (w: any) => w.findAllComponents(NDynamicInput).map((c: any) => c.props('value'))
const save = async (w: any) => { await w.find('[data-testid="save-ignore-patterns"]').trigger('click'); await flushPromises() }

beforeEach(() => {
    for (const m of [query, mutate, notify.success, notify.error, notify.warning]) m.mockReset()
    query.mockResolvedValue({ data: { packagePatterns: { patterns: [] } } })
    mutate.mockImplementation(async (o: any) => ({ data: { updateOrganizationIgnoreViolation: { uuid: 'o', ignoreViolation: { ...STORED, ...o.variables.ignoreViolation } } } }))
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
})

describe('the violation ignore patterns', () => {
    it('have no field for license violations, say where those are, and do not send them', async () => {
        const w = await open()
        expect(w.find('[data-testid="license-patterns-moved"]').text()).toBe('License violation ignore patterns are edited under Package exclusions. This list is on the '
            + 'Dependency-Track card of the organization\'s integrations.')
        expect(lists(w)).toEqual([['pkg:npm/s.*'], []])
        w.findAllComponents(NDynamicInput)[1].vm.$emit('update:value', ['pkg:npm/o.*'])
        await save(w)
        expect(mutate.mock.calls[0][0].variables).toEqual({ orgUuid: 'o', ignoreViolation: { securityViolationRegexIgnore: ['pkg:npm/s.*'], operationalViolationRegexIgnore: ['pkg:npm/o.*'] } })
        expect(w.emitted('saved')).toEqual([[{ ...STORED, operationalViolationRegexIgnore: ['pkg:npm/o.*'] }]])
        expect(notify.success).toHaveBeenCalledTimes(1)
    })

    it('say what a pattern is compared with', async () => {
        expect((await open()).text()).toContain('A pattern is compared with the purl of the component, not with its license, and must match all of it.')
    })

    it('a failed question about the entries brings no field back', async () => {
        query.mockRejectedValue(new Error('down'))
        expect(lists(await open())).toHaveLength(2)
    })

    it('a backend without entries by package URL: all three are here and are sent', async () => {
        query.mockRejectedValue(new Error('Validation error'))
        const w = await open()
        expect(w.find('[data-testid="license-patterns-moved"]').exists()).toBe(false)
        expect(lists(w)).toEqual([['pkg:npm/l.*'], ['pkg:npm/s.*'], []])
        await save(w)
        expect(mutate.mock.calls[0][0].variables.ignoreViolation).toEqual(STORED)
    })

    it('follow the stored organization, but not over what is typed', async () => {
        const w = await open()
        await w.setProps({ stored: { ...STORED, securityViolationRegexIgnore: ['pkg:npm/s2.*'] } })
        expect(lists(w)[0]).toEqual(['pkg:npm/s2.*'])
        w.findAllComponents(NDynamicInput)[0].vm.$emit('update:value', ['typed'])
        await flushPromises()
        await w.setProps({ stored: STORED })
        expect(lists(w)[0]).toEqual(['typed'])
    })

    it('a refusal is shown', async () => {
        mutate.mockRejectedValue(new Error('Not a valid pattern'))
        await save(await open())
        expect(notify.error.mock.calls[0][0]).toMatchObject({ meta: 'Save Failed', content: 'Not a valid pattern' })
    })
})
