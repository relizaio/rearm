// @vitest-environment happy-dom
//
// FDAW-61 row 23 (REQ-13, ARCHITECTURE r3 3.3, 3.4.1, 3.6): the Org Settings "SBOM Rules" panel, mounted. The list,
// the create and edit form, enable and disable, read-only without organization write, the server's refusals in the
// panel's own alert, the exact texts, and every free-text value rendered as literal text (markup typed into a rule
// creates no element).
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { NSelect } from 'naive-ui'
import { readFileSync } from 'fs'
import { resolve } from 'path'
import { print } from 'graphql'
import { withoutHtmlComments } from '@/utils/specText'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))

const { default: Panel } = await import('./OverlayRulesPanel.vue')
const { OVERLAY_RULES_INTRO, RULES_ORG_WRITE_SENTENCE, SBOM_OVERLAY_RULES, UPDATE_SBOM_OVERLAY_RULE, SET_SBOM_OVERLAY_RULE_STATUS,
    RULE_STALE_TEXT } = await import('@/utils/overlayRules')

const ORG = 'org-1'

function rule (patch: any = {}): any {
    return { uuid: 'r1', name: 'acme-npm', field: 'SUPPLIER', status: 'ACTIVE', version: 2, appliedVersion: 2, priority: 0,
        matcher: { form: 'TYPE', type: 'npm', namespace: null, name: null }, supplier: 'Acme Corp', levelOfSupport: null,
        justification: null, endOfSupportUnknown: null, classification: null, lastUpdatedByName: 'Ann',
        lastUpdatedDate: '2026-12-01T10:00:00Z', ...patch }
}

const listed = (rules: any[]) => ({ data: { sbomOverlayRules: rules } })

function driftError (): any {
    const err: any = new Error('Validation error (FieldUndefined@[sbomOverlayRules/classification]) : Field \'classification\' in type \'SbomOverlayRule\' is undefined')
    err.errors = [{ message: err.message, extensions: { classification: 'ValidationError' } }]
    return err
}

async function mountPanel (rules: any[], opts: { canWriteOrg?: boolean, degraded?: boolean } = {}) {
    if (opts.degraded) query.mockRejectedValueOnce(driftError())
    query.mockResolvedValueOnce(listed(rules))
    const w = mount(Panel, { props: { orgUuid: ORG, canWriteOrg: opts.canWriteOrg ?? true }, attachTo: document.body })
    await flushPromises()
    return w
}

const select = (w: any, id: string) => w.findAllComponents(NSelect).find((s: any) => s.attributes('data-testid') === id)
async function choose (w: any, id: string, value: any) {
    select(w, id).vm.$emit('update:value', value)
    await flushPromises()
}
async function type (w: any, id: string, value: string) {
    const el = w.find(`[data-testid="${id}"] input`).exists() ? w.find(`[data-testid="${id}"] input`) : w.find(`[data-testid="${id}"] textarea`)
    await el.setValue(value)
}
const saveDisabled = (w: any): boolean => (w.find('[data-testid="rule-save"]').element as HTMLButtonElement).disabled

async function openCreate (w: any) {
    await w.find('[data-testid="rules-create"]').trigger('click')
    await flushPromises()
    await type(w, 'rule-name', 'r')
    await type(w, 'rule-matcher-type', 'npm')
}

beforeEach(() => {
    query.mockReset()
    mutate.mockReset()
    document.body.innerHTML = ''
})

describe('OverlayRulesPanel: the list', () => {
    it('loads the rules of the organisation with the full document', async () => {
        const w = await mountPanel([rule()])
        expect(query.mock.calls[0][0]).toEqual({ query: SBOM_OVERLAY_RULES, variables: { orgUuid: ORG }, fetchPolicy: 'network-only' })
        expect(w.find('[data-testid="rule-row-r1"]').text()).toContain('acme-npm')
        w.unmount()
    })

    it('labels the matcher per form', async () => {
        const w = await mountPanel([
            rule({ uuid: 'a', matcher: { form: 'TYPE', type: 'pypi' } }),
            rule({ uuid: 'b', matcher: { form: 'NAMESPACE', type: 'npm', namespace: '@acme' } }),
            rule({ uuid: 'c', matcher: { form: 'NAME', type: 'pypi', name: 'pytest' } })
        ])
        expect(w.findAll('[data-testid="rule-matcher"]').map((m: any) => m.text()))
            .toEqual(['type pypi', 'namespace npm/@acme', 'name pypi/pytest'])
        w.unmount()
    })

    it('shows applying iff appliedVersion < version', async () => {
        const w = await mountPanel([rule({ uuid: 'a', version: 3, appliedVersion: 2 }), rule({ uuid: 'b', version: 3, appliedVersion: 3 })])
        expect(w.find('[data-testid="rule-row-a"] [data-testid="rule-applying"]').text()).toBe('applying')
        expect(w.find('[data-testid="rule-row-b"] [data-testid="rule-applying"]').exists()).toBe(false)
        w.unmount()
    })

    it('says so when the organisation has no rule', async () => {
        const w = await mountPanel([])
        expect(w.find('[data-testid="rules-empty"]').text()).toBe('No SBOM rules yet.')
        w.unmount()
    })

    it('renders the intro word for word from OVERLAY_RULES_INTRO', async () => {
        const w = await mountPanel([])
        const ps = w.findAll('[data-testid="rules-intro"] p').map((p: any) => p.element.textContent)
        expect(ps).toEqual([...OVERLAY_RULES_INTRO])
        for (const s of ['CycloneDX JSON, CSV and EXCEL', 'unless the export asks to include', 'vulnerability report (VDR)', 'single uploaded SBOM']) {
            expect(ps[2]).toContain(s)
        }
        w.unmount()
    })
})

describe('OverlayRulesPanel: access', () => {
    it('is read-only with the sentence for a caller without organization write', async () => {
        const w = await mountPanel([rule()], { canWriteOrg: false })
        expect(w.find('[data-testid="rules-org-write"]').text()).toBe(RULES_ORG_WRITE_SENTENCE)
        expect(w.find('[data-testid="rules-create"]').exists()).toBe(false)
        expect(w.find('[data-testid="rule-edit"]').exists()).toBe(false)
        expect(w.find('[data-testid="rule-status"]').exists()).toBe(false)
        expect(w.find('[data-testid="rule-save"]').exists()).toBe(false)
        w.unmount()
    })

    it('is editable for an organization writer', async () => {
        const w = await mountPanel([rule()])
        expect(w.find('[data-testid="rules-org-write"]').exists()).toBe(false)
        expect(w.find('[data-testid="rules-create"]').exists()).toBe(true)
        expect(w.find('[data-testid="rule-edit"]').exists()).toBe(true)
        expect(w.find('[data-testid="rule-status"]').text()).toBe('Disable')
        w.unmount()
    })
})

describe('OverlayRulesPanel: the form', () => {
    it.each(['NO_LONGER_MAINTAINED', 'ABANDONED'])('refuses Save for a SUPPORT %s rule without a justification', async (level) => {
        const w = await mountPanel([])
        await openCreate(w)
        await choose(w, 'rule-field', 'SUPPORT')
        await choose(w, 'rule-level', level)
        expect(saveDisabled(w)).toBe(true)
        expect(w.find('[data-testid="rule-basis-missing"]').text())
            .toBe(`a SUPPORT rule with levelOfSupport ${level} needs a justification`)
        await type(w, 'rule-justification', 'archived upstream')
        expect(saveDisabled(w)).toBe(false)
        expect(w.find('[data-testid="rule-basis-missing"]').exists()).toBe(false)
        w.unmount()
    })

    it('allows Save for an ACTIVELY_MAINTAINED rule without a justification', async () => {
        const w = await mountPanel([])
        await openCreate(w)
        await choose(w, 'rule-field', 'SUPPORT')
        await choose(w, 'rule-level', 'ACTIVELY_MAINTAINED')
        expect(saveDisabled(w)).toBe(false)
        w.unmount()
    })

    it('offers CLASSIFICATION when the read was full, with the two option labels', async () => {
        const w = await mountPanel([])
        await openCreate(w)
        expect(select(w, 'rule-field').props('options').map((o: any) => o.value)).toEqual(['SUPPLIER', 'CLASSIFICATION', 'SUPPORT'])
        await choose(w, 'rule-field', 'CLASSIFICATION')
        expect(select(w, 'rule-classification').props('options').map((o: any) => o.label))
            .toEqual(['Dev (left out of merged release SBOMs)', 'Runtime'])
        w.unmount()
    })

    it('does not offer CLASSIFICATION when the read was degraded', async () => {
        const w = await mountPanel([rule()], { degraded: true })
        expect(query).toHaveBeenCalledTimes(2)
        await openCreate(w)
        expect(select(w, 'rule-field').props('options').map((o: any) => o.value)).toEqual(['SUPPLIER', 'SUPPORT'])
        w.unmount()
    })

    it('fixes the field select on edit', async () => {
        const w = await mountPanel([rule()])
        await w.find('[data-testid="rule-edit"]').trigger('click')
        await flushPromises()
        expect(select(w, 'rule-field').props('disabled')).toBe(true)
        w.unmount()
        const c = await mountPanel([])
        await openCreate(c)
        expect(select(c, 'rule-field').props('disabled')).toBe(false)
        c.unmount()
    })

    it('saves an edit at the row\'s version and reloads the list', async () => {
        const w = await mountPanel([rule()])
        await w.find('[data-testid="rule-edit"]').trigger('click')
        await flushPromises()
        await type(w, 'rule-supplier', 'Acme GmbH')
        mutate.mockResolvedValueOnce({ data: { updateSbomOverlayRule: rule({ version: 3 }) } })
        query.mockResolvedValueOnce(listed([rule({ version: 3, appliedVersion: 2, supplier: 'Acme GmbH' })]))
        await w.find('[data-testid="rule-save"]').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0]).toEqual({ mutation: UPDATE_SBOM_OVERLAY_RULE, variables: { ruleUuid: 'r1', version: 2,
            rule: { name: 'acme-npm', field: 'SUPPLIER', priority: 0, matcher: { form: 'TYPE', type: 'npm' }, supplier: 'Acme GmbH' } } })
        expect(query).toHaveBeenCalledTimes(2)
        expect(w.find('[data-testid="rule-form"]').exists()).toBe(false)
        expect(w.find('[data-testid="rule-applying"]').exists()).toBe(true)
        w.unmount()
    })

    it('shows the stale-version refusal verbatim, keeps the form and reloads the list', async () => {
        const w = await mountPanel([rule()])
        await w.find('[data-testid="rule-edit"]').trigger('click')
        await flushPromises()
        mutate.mockRejectedValueOnce(new Error(RULE_STALE_TEXT))
        query.mockResolvedValueOnce(listed([rule({ version: 5 })]))
        await w.find('[data-testid="rule-save"]').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="rules-error"]').text()).toBe(RULE_STALE_TEXT)
        expect(w.find('[data-testid="rule-form"]').exists()).toBe(true)
        expect(query).toHaveBeenCalledTimes(2)
        w.unmount()
    })

    it('keeps the edit on the right row after a stale refusal, when other rules are loaded too', async () => {
        const w = await mountPanel([rule({ uuid: 'a', name: 'alpha' }), rule({ uuid: 'b', name: 'beta' })])
        await w.findAll('[data-testid="rule-edit"]')[1].trigger('click')
        await flushPromises()
        mutate.mockRejectedValueOnce(new Error(RULE_STALE_TEXT))
        query.mockResolvedValueOnce(listed([rule({ uuid: 'a', name: 'alpha' }), rule({ uuid: 'b', name: 'beta', version: 5 })]))
        await w.find('[data-testid="rule-save"]').trigger('click')
        await flushPromises()
        mutate.mockResolvedValueOnce({ data: { updateSbomOverlayRule: rule({ uuid: 'b', name: 'beta', version: 6 }) } })
        query.mockResolvedValueOnce(listed([rule({ uuid: 'a', name: 'alpha' }), rule({ uuid: 'b', name: 'beta', version: 6 })]))
        await w.find('[data-testid="rule-save"]').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[1][0].variables).toMatchObject({ ruleUuid: 'b', version: 5 })
        w.unmount()
    })

    it('enables and disables with the row\'s version', async () => {
        const w = await mountPanel([rule()])
        mutate.mockResolvedValueOnce({ data: { setSbomOverlayRuleStatus: rule({ status: 'DISABLED', version: 3 }) } })
        query.mockResolvedValueOnce(listed([rule({ status: 'DISABLED', version: 3 })]))
        await w.find('[data-testid="rule-status"]').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0]).toEqual({ mutation: SET_SBOM_OVERLAY_RULE_STATUS,
            variables: { ruleUuid: 'r1', version: 2, status: 'DISABLED' } })
        expect(w.find('[data-testid="rule-status"]').text()).toBe('Enable')
        w.unmount()
    })

    it('a stale status change shows the server\'s text and reloads', async () => {
        const w = await mountPanel([rule()])
        mutate.mockRejectedValueOnce(new Error(RULE_STALE_TEXT))
        query.mockResolvedValueOnce(listed([rule({ version: 4 })]))
        await w.find('[data-testid="rule-status"]').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="rules-error"]').text()).toBe(RULE_STALE_TEXT)
        expect(query).toHaveBeenCalledTimes(2)
        w.unmount()
    })

    it('a create on a degraded read sends the core document', async () => {
        const w = await mountPanel([], { degraded: true })
        await openCreate(w)
        await type(w, 'rule-supplier', 'Acme')
        mutate.mockResolvedValueOnce({ data: { createSbomOverlayRule: rule() } })
        query.mockResolvedValueOnce(listed([rule()]))
        await w.find('[data-testid="rule-save"]').trigger('click')
        await flushPromises()
        expect(print(mutate.mock.calls[0][0].mutation)).not.toContain('classification')
        expect(mutate.mock.calls[0][0].variables.orgUuid).toBe(ORG)
        w.unmount()
    })
})

describe('OverlayRulesPanel: the texts it renders', () => {
    it('holds none of round 1\'s over-claims', async () => {
        const w = await mountPanel([rule({ field: 'CLASSIFICATION', classification: 'DEV', supplier: null })])
        await openCreate(w)
        await choose(w, 'rule-field', 'CLASSIFICATION')
        const text = document.body.textContent ?? ''
        expect(text).not.toContain('every SBOM')
        expect(text).not.toContain('left out of exports')
        expect(w.find('[data-testid="rule-value"]').text()).toBe('Dev')
        w.unmount()
    })
})

/** Round 3, 3.4.1: every free-text member of a rule is literal text, in the table, in the form and in a refusal. */
describe('OverlayRulesPanel: markup', () => {
    const MARKUP = {
        name: '<b data-x="name">x</b>',
        supplier: '<img src=x onerror=alert(1) data-x="supplier">',
        ns: '<i data-x="ns">n</i>',
        pkg: '<svg onload=alert(1) data-x="pkg">',
        just: '<a href="javascript:alert(1)" data-x="just">j</a>',
        eos: '<u data-x="eos">t</u>',
        who: '<s data-x="who">w</s>'
    }
    const supplierRule = rule({ uuid: 's', name: MARKUP.name, supplier: MARKUP.supplier,
        matcher: { form: 'NAME', type: 'npm', namespace: MARKUP.ns, name: MARKUP.pkg }, lastUpdatedByName: MARKUP.who })
    const supportRule = rule({ uuid: 'p', name: 'support-rule', field: 'SUPPORT', supplier: null, levelOfSupport: 'ABANDONED',
        justification: MARKUP.just, endOfSupportUnknown: { code: 'OTHER', text: MARKUP.eos }, lastUpdatedByName: MARKUP.who })

    function noElementFrom (w: any) {
        for (const sel of ['[data-x]', 'img[onerror]', 'svg[onload]', 'a[href^="javascript"]']) {
            expect(w.find(sel).exists(), sel).toBe(false)
            expect(document.body.querySelector(sel), sel).toBeNull()
        }
    }

    it('the table shows every free-text member literally', async () => {
        const w = await mountPanel([supplierRule, supportRule])
        const text = w.element.textContent ?? ''
        for (const s of Object.values(MARKUP)) expect(text).toContain(s)
        noElementFrom(w)
        w.unmount()
    })

    it('the edit form puts each string unchanged into its input', async () => {
        const w = await mountPanel([supplierRule, supportRule])
        await w.findAll('[data-testid="rule-edit"]')[0].trigger('click')
        await flushPromises()
        const value = (id: string) => (w.find(`[data-testid="${id}"] input`).element as HTMLInputElement).value
        expect(value('rule-name')).toBe(MARKUP.name)
        expect(value('rule-supplier')).toBe(MARKUP.supplier)
        expect(value('rule-matcher-namespace')).toBe(MARKUP.ns)
        expect(value('rule-matcher-name')).toBe(MARKUP.pkg)
        noElementFrom(w)
        await w.find('[data-testid="rule-cancel"]').trigger('click')
        await w.findAll('[data-testid="rule-edit"]')[1].trigger('click')
        await flushPromises()
        expect((w.find('[data-testid="rule-justification"] textarea').element as HTMLTextAreaElement).value).toBe(MARKUP.just)
        expect(value('rule-eos-text')).toBe(MARKUP.eos)
        noElementFrom(w)
        w.unmount()
    })

    it('a refused save shows the server\'s text literally in the panel and raises no notification', async () => {
        const w = await mountPanel([rule()])
        await w.find('[data-testid="rule-edit"]').trigger('click')
        await flushPromises()
        mutate.mockRejectedValueOnce(new Error('<b data-x="msg">no</b>'))
        await w.find('[data-testid="rule-save"]').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="rules-error"]').text()).toBe('<b data-x="msg">no</b>')
        noElementFrom(w)
        expect(document.body.querySelector('.n-notification')).toBeNull()
        expect(query).toHaveBeenCalledOnce()
        w.unmount()
    })
})

describe('OverlayRulesPanel.vue source', () => {
    const source = withoutHtmlComments(readFileSync(resolve(__dirname, 'OverlayRulesPanel.vue'), 'utf8'))
        .replace(/\/\*[\s\S]*?\*\//g, '')
        .split('\n').map(l => l.replace(/(^|[^:])\/\/.*$/, '$1')).join('\n')

    it.each([/\bv-html\b/, /\binnerHTML\b/, /NTooltip/, /NPopover/, /\bellipsis\b/, /:title\b/, /useNotification/])(
        'holds no %s', (re) => {
            expect(source).not.toMatch(re)
        })
})

// FDAW-22 row 17 (3.6 item 7): a Make a rule from the Gaps view opens the create form once with the matcher.
describe('OverlayRulesPanel: the Gaps view prefill', () => {
    const PREFILL = { field: 'SUPPORT', form: 'NAMESPACE', type: 'npm', namespace: '@acme' } as const

    async function mountPrefilled (canWriteOrg: boolean) {
        query.mockResolvedValueOnce(listed([rule()]))
        const w = mount(Panel, { props: { orgUuid: ORG, canWriteOrg, prefill: PREFILL }, attachTo: document.body })
        await flushPromises()
        return w
    }

    it('opens the create form with the matcher, name and value empty', async () => {
        const w = await mountPrefilled(true)
        expect(w.find('[data-testid="rule-form"]').exists()).toBe(true)
        expect(select(w, 'rule-field').props('value')).toBe('SUPPORT')
        expect(select(w, 'rule-matcher-form').props('value')).toBe('NAMESPACE')
        expect((w.find('[data-testid="rule-matcher-type"] input').element as HTMLInputElement).value).toBe('npm')
        expect((w.find('[data-testid="rule-matcher-namespace"] input').element as HTMLInputElement).value).toBe('@acme')
        expect((w.find('[data-testid="rule-name"] input').element as HTMLInputElement).value).toBe('')
        expect(select(w, 'rule-level').props('value')).toBeNull()
        w.unmount()
    })

    it('opens it once: a closed form stays closed on the same prefill', async () => {
        const w = await mountPrefilled(true)
        await w.find('[data-testid="rule-cancel"]').trigger('click')
        await w.setProps({ prefill: { ...PREFILL } })
        await flushPromises()
        expect(w.find('[data-testid="rule-form"]').exists()).toBe(false)
        w.unmount()
    })

    it('is ignored without organization write', async () => {
        const w = await mountPrefilled(false)
        expect(w.find('[data-testid="rule-form"]').exists()).toBe(false)
        w.unmount()
    })
})
