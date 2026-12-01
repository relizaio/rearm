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
        collectBulkTargets: vi.fn(),
        collectSupplierCount: vi.fn(),
        bulkBackToCompose: vi.fn(),
        runBulkSupplier: vi.fn(),
        runBulkAttest: vi.fn(),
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
            ['supplier confirm', () => { ctx.bulkStage.value = 'confirm' }, ['Cancel', 'Back', 'Assign to 0 components']],
            ['supplier back to compose', () => { ctx.bulkStage.value = 'compose' }, COMPOSE],
            ['support compose', () => { ctx.bulkTab.value = 'support' }, COMPOSE],
            ['support confirm', () => { ctx.bulkStage.value = 'confirm' }, ['Cancel', 'Back', 'Apply to 0 components']],
            ['support back to compose', () => { ctx.bulkStage.value = 'compose' }, COMPOSE],
            ['missing hashes', () => { ctx.bulkTab.value = 'hashes' }, ['Cancel']],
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
})
