// @vitest-environment happy-dom
//
// FDAW-170 (architecture round 2, 3.2, T-4): the bulk support assessment footer of ReleaseView.vue, its own markup
// read from the file, mounted with the real naive-ui components and walked through the stages and tabs. With the
// footer in an n-space (naive-ui 2.45.x), going Back from the review stage left a dead Review selection button
// behind each time: 2, then 3. The footer must show exactly the buttons of the current stage and tab, and the one
// Review selection must call its own tab's collector.
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, nextTick, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { NButton, NSpace } from 'naive-ui'
import { bulkFooter } from '@/utils/__fixtures__/bulkFooter'
import { bulkConfirmLabel } from '@/utils/bulkSelectorForm'

function mountFooter () {
    const ctx = {
        bulkStage: ref('compose'),
        bulkTab: ref('supplier'),
        bulk: { submitting: ref(false), collecting: ref(false), requestCancel: vi.fn() },
        bulkErrors: ref<string[]>([]),
        bulkSupplierErrors: ref<string[]>([]),
        bulkSupplierCounting: ref(false),
        canWriteOrg: ref(true),
        bulkSelector: ref({ form: 'FILTER' }),
        bulkSelectorCount: ref(null),
        bulkCollected: ref({ ids: [] as string[] }),
        bulkForecast: ref({ write: 0, skipAttested: 0, failDated: 0, skipHeld: 0, skipHeldWithdrawn: 0, revived: 0, revivedHeld: 0 }),
        bulkModalOpen: ref(true),
        bulkHashesDone: ref(false),
        collectBulkTargets: vi.fn(),
        collectSupplierCount: vi.fn(),
        bulkBackToCompose: vi.fn(),
        runBulkSupplier: vi.fn(),
        runBulkAttest: vi.fn(),
        bulkConfirmLabel,
    }
    const w = mount(defineComponent({
        template: '<div data-testid="footer-host">' + bulkFooter().inner + '</div>',
        components: { NButton, NSpace },
        setup: () => ctx,
    }), { attachTo: document.body })
    return { w, ctx }
}

const buttons = (w: any): string[] => w.findAll('button').map((b: any) => b.text().replace(/\s+/g, ' ').trim())

describe('the bulk footer shows exactly the current stage and tab buttons (FDAW-170 T-4)', () => {
    it('walks supplier and support through review and back, then every tab, leaving one working Review selection', async () => {
        const { w, ctx } = mountFooter()
        const COMPOSE = ['Cancel', 'Review selection']
        const steps: [string, () => void, string[]][] = [
            ['supplier compose', () => {}, COMPOSE],
            ['supplier confirm', () => { ctx.bulkStage.value = 'confirm' }, ['Cancel', 'Back', 'Assign to components']],
            ['supplier back to compose', () => { ctx.bulkStage.value = 'compose' }, COMPOSE],
            ['support compose', () => { ctx.bulkTab.value = 'support' }, COMPOSE],
            ['support confirm', () => { ctx.bulkStage.value = 'confirm' }, ['Cancel', 'Back', 'Apply to components']],
            ['support back to compose', () => { ctx.bulkStage.value = 'compose' }, COMPOSE],
            ['missing hashes', () => { ctx.bulkTab.value = 'hashes' }, ['Cancel']],
            ['missing hashes done', () => { ctx.bulkHashesDone.value = true }, ['Close']],
            ['missing hashes again', () => { ctx.bulkHashesDone.value = false }, ['Cancel']],
            ['supplier again', () => { ctx.bulkTab.value = 'supplier' }, COMPOSE],
            ['support again', () => { ctx.bulkTab.value = 'support' }, COMPOSE],
        ]
        for (const [name, act, expected] of steps) {
            act()
            await nextTick()
            expect(buttons(w), name).toEqual(expected)
        }

        const review = () => w.findAll('button').filter((b: any) => b.text().trim() === 'Review selection')
        expect(review()).toHaveLength(1)
        await review()[0].trigger('click')
        expect(ctx.collectBulkTargets).toHaveBeenCalledTimes(1)
        expect(ctx.collectSupplierCount).not.toHaveBeenCalled()

        ctx.bulkTab.value = 'supplier'
        await nextTick()
        expect(review()).toHaveLength(1)
        await review()[0].trigger('click')
        expect(ctx.collectSupplierCount).toHaveBeenCalledTimes(1)
        expect(ctx.collectBulkTargets).toHaveBeenCalledTimes(1)
        w.unmount()
    })

    it('shows the EXPLICIT form label on the support confirm stage', async () => {
        const { w, ctx } = mountFooter()
        ctx.bulkTab.value = 'support'
        ctx.bulkSelector.value = { form: 'EXPLICIT' }
        ctx.bulkCollected.value = { ids: ['a', 'b'] }
        ctx.bulkForecast.value = { ...ctx.bulkForecast.value, write: 2 }
        ctx.bulkStage.value = 'confirm'
        await nextTick()
        expect(buttons(w)).toEqual(['Cancel', 'Back', 'Attest 2 components'])
        w.unmount()
    })

    it('the confirm buttons drop the count at zero and are singular at one (FDAW-319)', async () => {
        const { w, ctx } = mountFooter()
        const disabled = (id: string) => w.find(`[data-testid="${id}"]`).attributes('disabled') !== undefined
        ctx.bulkStage.value = 'confirm'

        ctx.bulkTab.value = 'supplier'
        ctx.bulkSelectorCount.value = { matched: 0, overCap: false } as any
        await nextTick()
        expect(buttons(w)).toEqual(['Cancel', 'Back', 'Assign to components'])
        expect(disabled('bulk-supplier-confirm')).toBe(true)
        ctx.bulkSelectorCount.value = { matched: 1, overCap: false } as any
        await nextTick()
        expect(buttons(w)).toEqual(['Cancel', 'Back', 'Assign to 1 component'])
        expect(disabled('bulk-supplier-confirm')).toBe(false)

        ctx.bulkTab.value = 'support'
        ctx.bulkSelector.value = { form: 'EXPLICIT' }
        ctx.bulkCollected.value = { ids: [] }
        ctx.bulkForecast.value = { ...ctx.bulkForecast.value, write: 0 }
        await nextTick()
        expect(buttons(w)).toEqual(['Cancel', 'Back', 'Attest components'])
        expect(disabled('bulk-confirm')).toBe(true)
        ctx.bulkCollected.value = { ids: ['a'] }
        ctx.bulkForecast.value = { ...ctx.bulkForecast.value, write: 1 }
        await nextTick()
        expect(buttons(w)).toEqual(['Cancel', 'Back', 'Attest 1 component'])
        expect(disabled('bulk-confirm')).toBe(false)

        ctx.bulkSelector.value = { form: 'TYPE' }
        ctx.bulkSelectorCount.value = { matched: 0, overCap: false } as any
        await nextTick()
        expect(buttons(w)).toEqual(['Cancel', 'Back', 'Apply to components'])
        expect(disabled('bulk-confirm')).toBe(true)
        ctx.bulkSelectorCount.value = { matched: 1, overCap: false } as any
        await nextTick()
        expect(buttons(w)).toEqual(['Cancel', 'Back', 'Apply to 1 component'])
        expect(disabled('bulk-confirm')).toBe(false)
        ctx.bulkSelectorCount.value = { matched: 3, overCap: false } as any
        await nextTick()
        expect(buttons(w)).toEqual(['Cancel', 'Back', 'Apply to 3 components'])
        w.unmount()
    })
})

// FDAW-489 4.4 items 8-10: the EXPLICIT support confirm button counts what the forecast writes, not every walked id,
// and cannot be pressed when the forecast writes nothing.
describe('the attest button counts the forecast writes (FDAW-489 D)', () => {
    const TWELVE = ['a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k', 'l']
    async function explicitConfirm (write: number) {
        const { w, ctx } = mountFooter()
        ctx.bulkTab.value = 'support'
        ctx.bulkSelector.value = { form: 'EXPLICIT' }
        ctx.bulkCollected.value = { ids: TWELVE }
        ctx.bulkForecast.value = { ...ctx.bulkForecast.value, write }
        ctx.bulkStage.value = 'confirm'
        await nextTick()
        const disabled = w.find('[data-testid="bulk-confirm"]').attributes('disabled') !== undefined
        return { w, label: w.find('[data-testid="bulk-confirm"]').text().replace(/\s+/g, ' ').trim(), disabled }
    }

    it('12 walked ids, 8 writes: "Attest 8 components", enabled', async () => {
        const { w, label, disabled } = await explicitConfirm(8)
        expect(label).toBe('Attest 8 components')
        expect(disabled).toBe(false)
        w.unmount()
    })

    it('12 walked ids, 0 writes: "Attest components", disabled', async () => {
        const { w, label, disabled } = await explicitConfirm(0)
        expect(label).toBe('Attest components')
        expect(disabled).toBe(true)
        w.unmount()
    })

    it('12 walked ids, 1 write: "Attest 1 component", enabled', async () => {
        const { w, label, disabled } = await explicitConfirm(1)
        expect(label).toBe('Attest 1 component')
        expect(disabled).toBe(false)
        w.unmount()
    })
})
