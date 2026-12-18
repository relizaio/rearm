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
        await nextTick()
        expect(buttons(w)).toEqual(['Cancel', 'Back', 'Attest components'])
        expect(disabled('bulk-confirm')).toBe(true)
        ctx.bulkCollected.value = { ids: ['a'] }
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
