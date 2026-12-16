// @vitest-environment happy-dom
//
// TPF-323 does not edit the expression builder. These pin the rule editor's own first-scan warning
// and its button as they are, and that the builder draws neither in the guard form's mode: they pass
// before the change as well as after, and fail if a later change alters the rule editor.
import { describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { NRadioGroup } from 'naive-ui'
import CelExpressionBuilder from './CelExpressionBuilder.vue'

const ENABLE = 'Enable Wait for First Scan'

async function mounted (props: Record<string, unknown>) {
    const w = mount(CelExpressionBuilder, { props: { approvalEntryOptions: [], ...props } })
    await flushPromises()
    return w
}

function enableButton (w: ReturnType<typeof mount>) {
    return w.findAll('button').find(b => b.text() === ENABLE)
}

describe('the rule editor first-scan warning is unchanged', () => {
    it('T-2918 the rule editor warning and button', async () => {
        const w = await mounted({ modelValue: 'release.criticalVulns == 0' })
        expect(w.text()).toContain(ENABLE)
        await enableButton(w)!.trigger('click')
        expect(w.emitted('set-precondition')).toEqual([['release.firstScanned == true']])

        const withPre = await mounted({
            modelValue: 'release.criticalVulns == 0',
            preconditionCelExpression: 'release.lifecycle == "DRAFT"',
        })
        await enableButton(withPre)!.trigger('click')
        expect(withPre.emitted('set-precondition'))
            .toEqual([['(release.lifecycle == "DRAFT") && release.firstScanned == true']])
    })

    it('T-2919 when the rule editor does not warn', async () => {
        const cases: Record<string, unknown>[] = [
            { modelValue: 'release.criticalVulns == 0', preconditionCelExpression: 'release.firstScanned == true' },
            { modelValue: 'release.criticalVulns == 0', suppressFirstScannedWarning: true },
            { modelValue: 'release.criticalVulns == 0 && release.firstScanned == true' },
            { modelValue: 'release.lifecycle == "DRAFT"' },
        ]
        for (const props of cases) {
            const w = await mounted(props)
            expect(w.find('textarea').exists(), JSON.stringify(props)).toBe(false)
            expect(w.text(), JSON.stringify(props)).not.toContain(ENABLE)
        }
    })

    it('T-2920 the builder as the guard form mounts it, and the rule editor text mode', async () => {
        const guardMount = await mounted({ modelValue: 'release.criticalVulns == 0', celOnly: true })
        expect(guardMount.find('textarea').exists()).toBe(true)
        expect(guardMount.text()).not.toContain(ENABLE)
        expect(guardMount.find('[data-testid="guard-first-scan-warning"]').exists()).toBe(false)

        const ruleMount = await mounted({ modelValue: 'release.criticalVulns == 0' })
        expect(ruleMount.text()).toContain(ENABLE)
        ruleMount.findAllComponents(NRadioGroup)[0].vm.$emit('update:value', 'cel')
        await flushPromises()
        expect(ruleMount.find('textarea').exists()).toBe(true)
        expect(ruleMount.text()).not.toContain(ENABLE)
    })
})
