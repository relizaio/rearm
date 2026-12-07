// @vitest-environment happy-dom
//
// The SBOM profile editor (task TEA-30, design 4.3 rows 12 to 15): the pre-fill and the source and
// effective lines, the tooltips, the support-injection rule, the conflict alert and the mode radio,
// a FOLLOW row, the save and the create mode (Override pre-selected; Follow offered only where a
// perspective of the component defines the typed name, listing only those), and the delete with the server's refusal shown as
// text in the object form of SweetAlert2. The GraphQL client and Swal are mocked.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { NFormItem, NSelect } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))

const { default: Editor } = await import('./SbomProfileEditor.vue')
const { default: FieldLabel } = await import('./FieldLabel.vue')
const {
    SBOM_COMPONENT_SCOPE_OPTIONS, SBOM_DEPENDENCY_DEPTH_OPTIONS, SBOM_EXCLUDED_COVERAGE_OPTIONS, SBOM_EXCLUDED_SCOPE_OPTIONS,
    SBOM_FIELD_HELP, SBOM_INTERNAL_METADATA_OPTIONS, SBOM_LOCAL_PATHS_OPTIONS, SBOM_PERSONAL_DATA_OPTIONS,
    SBOM_PROFILE_FIELDS, SBOM_SOURCES_OPTIONS, SBOM_STRUCTURE_OPTIONS, SBOM_SUPPORT_METADATA_OPTIONS,
    SBOM_VULNERABILITY_DOCUMENTS_OPTIONS, sbomBuiltInDefaults, sbomProfileInput,
} = await import('@/utils/sbomProfile')

const P1 = { uuid: 'p1', name: 'Payments', type: 'PERSPECTIVE' }
const P2 = { uuid: 'p2', name: 'Retail', type: 'PERSPECTIVE' }
const profile = (changes: Record<string, any> = {}) => ({ ...sbomBuiltInDefaults(), name: 'top', revision: 2, ...changes })
const resolved = (source: string, p: any, sourceObject: string | null = null) =>
    ({ status: 'RESOLVED', source, sourceObject, profile: p, conflictingPerspectives: [] })

function view (changes: Record<string, any> = {}) {
    const parent = resolved('ORGANIZATION', profile({ dependencyDepth: 'TOP_LEVEL_ONLY', structure: 'HIERARCHICAL' }))
    return { stored: null, effective: parent, parent, supportInjection: 'ENABLED', ...changes }
}

const operation = (opts: any) => (opts.query ?? opts.mutation)?.definitions?.[0]?.name?.value

async function mountWith (v: any, props: Record<string, any> = {}) {
    query.mockResolvedValue({ data: { sbomProfileEditorView: v } })
    const w = mount(Editor, { props: { orgUuid: 'o1', scope: 'COMPONENT', objectUuid: 'c1', name: 'top', isWritable: true,
        installationType: 'SAAS', perspectiveOptions: [{ label: 'Payments', value: 'p1' }, { label: 'Retail', value: 'p2' }],
        ...props } })
    await flushPromises()
    return w
}

const select = (w: any, testid: string) =>
    w.findAllComponents(NSelect).find((s: any) => s.attributes('data-testid') === testid)

const SELECT_TESTIDS: Record<string, string> = {
    dependencyDepth: 'sbom-dependency-depth', componentScope: 'sbom-component-scope', structure: 'sbom-structure',
    sources: 'sbom-sources', excludedCoverage: 'sbom-excluded-coverage', supportMetadata: 'sbom-support-metadata',
    internalMetadata: 'sbom-internal-metadata', excludedScope: 'sbom-excluded-scope', personalData: 'sbom-personal-data',
    localPaths: 'sbom-local-paths', vulnerabilityDocuments: 'sbom-vulnerability-documents',
}

const SELECT_OPTIONS: Record<string, { value: string }[]> = {
    dependencyDepth: SBOM_DEPENDENCY_DEPTH_OPTIONS, componentScope: SBOM_COMPONENT_SCOPE_OPTIONS,
    structure: SBOM_STRUCTURE_OPTIONS, sources: SBOM_SOURCES_OPTIONS, excludedCoverage: SBOM_EXCLUDED_COVERAGE_OPTIONS,
    supportMetadata: SBOM_SUPPORT_METADATA_OPTIONS, internalMetadata: SBOM_INTERNAL_METADATA_OPTIONS,
    excludedScope: SBOM_EXCLUDED_SCOPE_OPTIONS, personalData: SBOM_PERSONAL_DATA_OPTIONS, localPaths: SBOM_LOCAL_PATHS_OPTIONS,
    vulnerabilityDocuments: SBOM_VULNERABILITY_DOCUMENTS_OPTIONS,
}

// FDAW-46 row 22: the label each field's form item shows (architecture 3.3), literal on purpose.
const SELECT_LABELS: Record<string, string> = {
    dependencyDepth: 'Dependency depth', componentScope: 'Component scope', structure: 'SBOM structure',
    sources: 'SBOM sources', excludedCoverage: 'Excluded coverage', supportMetadata: 'Support metadata',
    internalMetadata: 'Internal metadata', excludedScope: 'Excluded-scope components', personalData: 'Personal data',
    localPaths: 'Local build paths', vulnerabilityDocuments: 'Vulnerability documents',
}

describe('SbomProfileEditor', () => {
    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        mutate.mockResolvedValue({ data: { saveSbomProfile: { name: 'top' }, deleteSbomProfile: true } })
    })

    it('row 12: pre-fills from the organization r2, says so, offers no delete, and carries every tooltip', async () => {
        const w = await mountWith(view())
        expect(query.mock.calls[0][0].variables).toEqual({ org: 'o1', scope: 'COMPONENT', object: 'c1', name: 'top' })
        expect(operation(query.mock.calls[0][0])).toBe('SbomProfileEditorView')
        expect(select(w, 'sbom-dependency-depth').props('value')).toBe('TOP_LEVEL_ONLY')
        expect(select(w, 'sbom-structure').props('value')).toBe('HIERARCHICAL')
        expect(w.find('[data-testid="sbom-source"]').text()).toContain('pre-filled from organization, revision 2')
        expect(w.find('[data-testid="sbom-effective"]').text()).toBe('In use here: organization, revision 2')
        expect(w.find('[data-testid="sbom-delete"]').exists()).toBe(false)
        const labels = w.findAllComponents(FieldLabel)
        for (const f of SBOM_PROFILE_FIELDS) {
            expect(select(w, SELECT_TESTIDS[f]), f).toBeDefined()
            expect(select(w, SELECT_TESTIDS[f]).props('options'), f).toEqual(SELECT_OPTIONS[f])
            expect(labels.some((l: any) => l.props('tip') === SBOM_FIELD_HELP[f]), f).toBe(true)
        }
        expect(select(w, 'sbom-vulnerability-documents').props('disabled')).toBe(true)
    })

    it('row 12: support injection DISABLED keeps support metadata at EXCLUDE, disabled, with the reason', async () => {
        const w = await mountWith(view({ supportInjection: 'DISABLED',
            parent: resolved('ORGANIZATION', profile({ supportMetadata: 'INCLUDE' })) }))
        expect(select(w, 'sbom-support-metadata').props('disabled')).toBe(true)
        expect(select(w, 'sbom-support-metadata').props('value')).toBe('EXCLUDE')
        expect(w.find('[data-testid="sbom-support-metadata-reason"]').exists()).toBe(true)
    })

    it('row 13: a CONFLICT parent names both perspectives; the mode radio is Pro only', async () => {
        const conflicted = view({ parent: { status: 'CONFLICT', source: null, sourceObject: null, profile: null,
            conflictingPerspectives: [P1, P2] } })
        const pro = await mountWith(conflicted)
        const alert = pro.find('[data-testid="sbom-conflict"]')
        expect(alert.text()).toContain('Payments')
        expect(alert.text()).toContain('Retail')
        expect(pro.find('[data-testid="sbom-mode"]').exists()).toBe(true)
        const ce = await mountWith(conflicted, { installationType: 'OSS' })
        expect(ce.find('[data-testid="sbom-mode"]').exists()).toBe(false)
    })

    it('row 13: a stored FOLLOW row shows its perspective and no fields; OVERRIDE brings the parent-filled fields', async () => {
        const w = await mountWith(view({ stored: { name: 'top', mode: 'FOLLOW_PERSPECTIVE', followedPerspective: 'p2' } }))
        expect(select(w, 'sbom-follow-perspective').props('value')).toBe('p2')
        expect(w.find('[data-testid="sbom-fields"]').exists()).toBe(false)
        await w.findAll('[data-testid="sbom-mode"] input[type="radio"]')
            .find((i: any) => (i.element as HTMLInputElement).value === 'OVERRIDE')!.setValue(true)
        await flushPromises()
        expect(w.find('[data-testid="sbom-fields"]').exists()).toBe(true)
        expect(select(w, 'sbom-dependency-depth').props('value')).toBe('TOP_LEVEL_ONLY')
    })

    it('row 14: Save sends the input of the form and emits saved', async () => {
        const w = await mountWith(view())
        await select(w, 'sbom-component-scope').vm.$emit('update:value', 'RUNTIME_ONLY')
        await w.find('[data-testid="sbom-save"]').trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        const vars = mutate.mock.calls[0][0].variables
        expect(operation(mutate.mock.calls[0][0])).toBe('SaveSbomProfile')
        const expectedForm = { ...sbomBuiltInDefaults(), mode: 'OVERRIDE', dependencyDepth: 'TOP_LEVEL_ONLY',
            structure: 'HIERARCHICAL', componentScope: 'RUNTIME_ONLY' }
        expect(vars).toEqual({ org: 'o1', scope: 'COMPONENT', object: 'c1', name: 'top',
            profile: sbomProfileInput(expectedForm, 'COMPONENT') })
        expect(vars.profile.componentScope).toBe('RUNTIME_ONLY')
        expect(vars.profile).not.toHaveProperty('optionalDependencies')
        expect(w.emitted('saved')).toHaveLength(1)
    })

    it('row 14: a refused save shows the parsed text in the object form, one argument, and emits nothing', async () => {
        const w = await mountWith(view())
        mutate.mockRejectedValueOnce(new Error('supportMetadata INCLUDE is refused while support injection is DISABLED'))
        await w.find('[data-testid="sbom-save"]').trigger('click')
        await flushPromises()
        expect(fire).toHaveBeenCalledTimes(1)
        expect(fire.mock.calls[0]).toHaveLength(1)
        expect(fire.mock.calls[0][0]).toEqual({ title: 'Error!',
            text: 'supportMetadata INCLUDE is refused while support injection is DISABLED', icon: 'error' })
        expect(fire.mock.calls[0][0]).not.toHaveProperty('html')
        expect(w.emitted('saved')).toBeUndefined()
    })

    it('row 14: create mode disables Save for a bad name and saves the typed one', async () => {
        const w = await mountWith(view(), { name: null })
        expect(query).not.toHaveBeenCalled()
        const input = w.find('[data-testid="sbom-name"] input')
        await input.setValue('bad name')
        await flushPromises()
        expect(w.find('[data-testid="sbom-name-error"]').exists()).toBe(true)
        expect(w.find('[data-testid="sbom-save"]').attributes('disabled')).toBeDefined()
        await input.setValue('top')
        await input.trigger('blur')
        await flushPromises()
        expect(w.find('[data-testid="sbom-name-error"]').exists()).toBe(false)
        expect(w.find('[data-testid="sbom-save"]').attributes('disabled')).toBeUndefined()
        expect(query.mock.calls.at(-1)![0].variables.name).toBe('top')
        await w.find('[data-testid="sbom-save"]').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables.name).toBe('top')
    })

    describe('create mode at COMPONENT scope', () => {
        const radios = (w: any) => w.findAll('[data-testid="sbom-mode"] input[type="radio"]')
        const modeValues = (w: any) => radios(w).map((i: any) => (i.element as HTMLInputElement).value)
        const checkedMode = (w: any) => (radios(w).find((i: any) => (i.element as HTMLInputElement).checked)?.element as HTMLInputElement)?.value
        async function typeName (w: any, name: string) {
            const input = w.find('[data-testid="sbom-name"] input')
            await input.setValue(name)
            await input.trigger('blur')
            await flushPromises()
        }
        const byName = (views: Record<string, any>) => query.mockImplementation(async (opts: any) =>
            ({ data: { sbomProfileEditorView: views[opts.variables.name] ?? view() } }))

        it('pre-selects Override before and after a name is typed, and Save is enabled for a good name', async () => {
            const w = await mountWith(view(), { name: null })
            expect(checkedMode(w)).toBe('OVERRIDE')
            await typeName(w, 'fresh')
            expect(checkedMode(w)).toBe('OVERRIDE')
            expect(w.find('[data-testid="sbom-save"]').attributes('disabled')).toBeUndefined()
            await w.find('[data-testid="sbom-save"]').trigger('click')
            await flushPromises()
            expect(mutate.mock.calls[0][0].variables.profile.mode).toBe('OVERRIDE')
        })

        it('hides Follow, with the reason, while no perspective defines the name', async () => {
            const w = await mountWith(view(), { name: null })
            expect(modeValues(w)).toEqual(['OVERRIDE'])
            expect(w.find('[data-testid="sbom-follow-unavailable"]').text())
                .toBe("Follow is available once one of this component's perspectives defines this name")
            await typeName(w, 'fresh')
            expect(modeValues(w)).toEqual(['OVERRIDE'])
            expect(w.find('[data-testid="sbom-follow-unavailable"]').exists()).toBe(true)
        })

        it('offers Follow where one perspective defines the name, listing only that one', async () => {
            byName({ top: view({ parent: resolved('PERSPECTIVE', profile(), 'p2') }) })
            const w = mount(Editor, { props: { orgUuid: 'o1', scope: 'COMPONENT', objectUuid: 'c1', name: null, isWritable: true,
                installationType: 'SAAS', perspectiveOptions: [{ label: 'Payments', value: 'p1' }, { label: 'Retail', value: 'p2' }] } })
            await flushPromises()
            await typeName(w, 'top')
            expect(modeValues(w)).toEqual(['OVERRIDE', 'FOLLOW_PERSPECTIVE'])
            expect(w.find('[data-testid="sbom-follow-unavailable"]').exists()).toBe(false)
            expect(checkedMode(w)).toBe('OVERRIDE')
            await radios(w).find((i: any) => (i.element as HTMLInputElement).value === 'FOLLOW_PERSPECTIVE')!.setValue(true)
            await flushPromises()
            expect(select(w, 'sbom-follow-perspective').props('options')).toEqual([{ value: 'p2', label: 'Retail' }])
        })

        it('a CONFLICT of the name lists every perspective defining it', async () => {
            const P3 = { uuid: 'p3', name: 'Wholesale', type: 'PERSPECTIVE' }
            byName({ top: view({ parent: { status: 'CONFLICT', source: 'PERSPECTIVE', sourceObject: null, profile: null,
                conflictingPerspectives: [P1, P3] } }) })
            const w = mount(Editor, { props: { orgUuid: 'o1', scope: 'COMPONENT', objectUuid: 'c1', name: null, isWritable: true,
                installationType: 'SAAS', perspectiveOptions: [{ label: 'Payments', value: 'p1' }, { label: 'Retail', value: 'p2' },
                    { label: 'Wholesale', value: 'p3' }] } })
            await flushPromises()
            await typeName(w, 'top')
            await radios(w).find((i: any) => (i.element as HTMLInputElement).value === 'FOLLOW_PERSPECTIVE')!.setValue(true)
            await flushPromises()
            expect(select(w, 'sbom-follow-perspective').props('options').map((o: any) => o.value)).toEqual(['p1', 'p3'])
        })

        it('a chosen Follow falls back to Override when the name changes to one no perspective defines', async () => {
            byName({ top: view({ parent: resolved('PERSPECTIVE', profile(), 'p2') }) })
            const w = mount(Editor, { props: { orgUuid: 'o1', scope: 'COMPONENT', objectUuid: 'c1', name: null, isWritable: true,
                installationType: 'SAAS', perspectiveOptions: [{ label: 'Payments', value: 'p1' }, { label: 'Retail', value: 'p2' }] } })
            await flushPromises()
            await typeName(w, 'top')
            await radios(w).find((i: any) => (i.element as HTMLInputElement).value === 'FOLLOW_PERSPECTIVE')!.setValue(true)
            await flushPromises()
            await select(w, 'sbom-follow-perspective').vm.$emit('update:value', 'p2')
            expect(checkedMode(w)).toBe('FOLLOW_PERSPECTIVE')
            // An invalid name clears the view, and with it the perspectives defining the name.
            await typeName(w, 'bad name')
            expect(checkedMode(w)).toBe('OVERRIDE')
            expect(modeValues(w)).toEqual(['OVERRIDE'])
            await typeName(w, 'top')
            await radios(w).find((i: any) => (i.element as HTMLInputElement).value === 'FOLLOW_PERSPECTIVE')!.setValue(true)
            await flushPromises()
            expect(checkedMode(w)).toBe('FOLLOW_PERSPECTIVE')
            await typeName(w, 'other')
            expect(checkedMode(w)).toBe('OVERRIDE')
            expect(modeValues(w)).toEqual(['OVERRIDE'])
            expect(w.find('[data-testid="sbom-fields"]').exists()).toBe(true)
        })

        it('edit mode keeps every mode and every perspective', async () => {
            const w = await mountWith(view({ stored: { name: 'top', mode: 'FOLLOW_PERSPECTIVE', followedPerspective: 'p2' } }))
            expect(modeValues(w)).toEqual(['OVERRIDE', 'FOLLOW_PERSPECTIVE'])
            expect(w.find('[data-testid="sbom-follow-unavailable"]').exists()).toBe(false)
            expect(select(w, 'sbom-follow-perspective').props('options').map((o: any) => o.value)).toEqual(['p1', 'p2'])
        })
    })

    it('row 15: Delete confirms with the default text; cancel sends nothing; confirm deletes and emits removed', async () => {
        const w = await mountWith(view({ stored: profile({ name: 'default' }) }),
            { scope: 'ORGANIZATION', objectUuid: null, name: 'default' })
        fire.mockResolvedValueOnce({ isConfirmed: false })
        await w.find('[data-testid="sbom-delete"]').trigger('click')
        await flushPromises()
        expect(fire.mock.calls[0]).toHaveLength(1)
        expect(fire.mock.calls[0][0].title).toBe('Delete SBOM profile?')
        expect(fire.mock.calls[0][0].text).toContain('This scope then resolves default from its parent')
        expect(mutate).not.toHaveBeenCalled()

        fire.mockResolvedValueOnce({ isConfirmed: true })
        await w.find('[data-testid="sbom-delete"]').trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(operation(mutate.mock.calls[0][0])).toBe('DeleteSbomProfile')
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: 'o1', scope: 'ORGANIZATION', object: null, name: 'default' })
        expect(w.emitted('removed')).toEqual([['default']])
    })

    it('row 15: a refusal naming a component with markup shows the refusal entry alone as text, one object argument, and emits nothing', async () => {
        const sentence = 'SBOM profile top of the organization cannot be deleted: the FDA_PREMARKET package settings of '
            + 'component <img src=x onerror=alert(1)> name it and it would no longer resolve there; point them at another profile first'
        const w = await mountWith(view({ stored: profile() }), { scope: 'ORGANIZATION', objectUuid: null })
        fire.mockResolvedValueOnce({ isConfirmed: true })
        const NULL_TEXT = "The field at path '/deleteSbomProfile' was declared as a non null type, but the code involved in "
            + 'retrieving data has wrongly returned a null value.  The graphql specification requires that the parent '
            + 'field be set to null, or if that is non nullable that it bubble up null to its parent and so on. The '
            + "non-nullable type is 'Boolean' within parent type 'Mutation'"
        mutate.mockRejectedValueOnce(Object.assign(new Error(sentence + '\n' + NULL_TEXT), { errors: [
            { message: sentence, extensions: { classification: 'BAD_REQUEST' } },
            { message: NULL_TEXT, path: ['deleteSbomProfile'], extensions: { classification: 'NullValueInNonNullableField' } },
        ] }))
        await w.find('[data-testid="sbom-delete"]').trigger('click')
        await flushPromises()
        expect(fire).toHaveBeenCalledTimes(2)
        expect(fire.mock.calls[1]).toHaveLength(1)
        expect(typeof fire.mock.calls[1][0]).toBe('object')
        expect(fire.mock.calls[1][0]).toEqual({ title: 'Error!', text: sentence, icon: 'error' })
        expect(fire.mock.calls[1][0].text).not.toContain('\n')
        expect(fire.mock.calls[1][0].text).not.toContain('declared as a non null type')
        expect(fire.mock.calls.every(c => c.length === 1 && !('html' in c[0]))).toBe(true)
        expect(w.emitted('removed')).toBeUndefined()
    })

    it('a read-only editor says so and offers no Save', async () => {
        const w = await mountWith(view(), { isWritable: false })
        expect(w.text()).toContain('Read-only: changing SBOM profiles needs admin rights here.')
        expect(w.find('[data-testid="sbom-save"]').exists()).toBe(false)
    })
})

// FDAW-46 (FDAW-19 C1c) row 22: each select bound to its own field, label and help text; the three
// switches pre-filled and saved per field; the built-in fda read only, with a copy under another name.
const SWITCHES = ['excludedScope', 'personalData', 'localPaths'] as const
const FDA = { ...sbomBuiltInDefaults(), name: 'fda', revision: 0, description: 'Built-in FDA premarket recipe',
    componentScope: 'RUNTIME_ONLY', excludedCoverage: ['DEV', 'TEST', 'BUILD_TIME'], supportMetadata: 'INCLUDE' }
const ORG = { scope: 'ORGANIZATION', objectUuid: null }

describe('SbomProfileEditor: the four knobs and the built-in fda (FDAW-46 row 22)', () => {
    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        mutate.mockResolvedValue({ data: { saveSbomProfile: { name: 'top' }, deleteSbomProfile: true } })
    })

    it('each field has one form item holding its select and one label with its own text and help', async () => {
        const w = await mountWith(view())
        const items = w.findAllComponents(NFormItem)
        for (const f of SBOM_PROFILE_FIELDS) {
            const holding = items.filter((i: any) => i.findAllComponents(NSelect)
                .some((s: any) => s.attributes('data-testid') === SELECT_TESTIDS[f]))
            expect(holding, f).toHaveLength(1)
            const labels = holding[0].findAllComponents(FieldLabel)
            expect(labels, f).toHaveLength(1)
            expect(labels[0].props('label'), f).toBe(SELECT_LABELS[f])
            expect(labels[0].props('tip'), f).toBe(SBOM_FIELD_HELP[f])
        }
    })

    it('the selects follow the field order; the four new ones are single and enabled, injection off too (mutation)', async () => {
        const w = await mountWith(view({ supportInjection: 'DISABLED' }))
        const order = w.findAllComponents(NSelect).map((s: any) => s.attributes('data-testid'))
            .filter((t: string) => Object.values(SELECT_TESTIDS).includes(t))
        expect(order).toEqual(SBOM_PROFILE_FIELDS.map(f => SELECT_TESTIDS[f]))
        for (const f of ['componentScope', ...SWITCHES]) {
            expect(select(w, SELECT_TESTIDS[f]).props('multiple'), f).toBe(false)
            expect(select(w, SELECT_TESTIDS[f]).props('disabled'), f).toBe(false)
        }
    })

    it.each(SWITCHES)('a stored row with %s INCLUDE pre-fills it, the other two EXCLUDE', async (s) => {
        const w = await mountWith(view({ stored: profile({ [s]: 'INCLUDE' }) }))
        expect(select(w, SELECT_TESTIDS[s]).props('value')).toBe('INCLUDE')
        for (const other of SWITCHES.filter(o => o !== s)) expect(select(w, SELECT_TESTIDS[other]).props('value'), other).toBe('EXCLUDE')
    })

    it.each(SWITCHES)('setting %s to INCLUDE saves it, the other two EXCLUDE', async (s) => {
        const w = await mountWith(view())
        await select(w, SELECT_TESTIDS[s]).vm.$emit('update:value', 'INCLUDE')
        await w.find('[data-testid="sbom-save"]').trigger('click')
        await flushPromises()
        const sent = mutate.mock.calls[0][0].variables.profile
        expect(sent[s]).toBe('INCLUDE')
        for (const other of SWITCHES.filter(o => o !== s)) expect(sent[other], other).toBe('EXCLUDE')
    })

    const BUILT_IN = resolved('DEFAULT', FDA)
    const NOT_FOUND = { status: 'NOT_FOUND', source: null, sourceObject: null, profile: null, conflictingPerspectives: [] }
    const fdaView = (changes: Record<string, any> = {}) => view({ parent: BUILT_IN, effective: BUILT_IN, ...changes })
    const freeView = (changes: Record<string, any> = {}) => view({ parent: NOT_FOUND, effective: NOT_FOUND, ...changes })
    /** The editor on fda, its other names answered by `views` (free when absent). */
    async function mountFda (views: Record<string, any> = {}, props: Record<string, any> = ORG) {
        const w = await mountWith(fdaView(), { name: 'fda', ...props })
        query.mockImplementation(async (opts: any) => {
            const v = opts.variables.name in views ? views[opts.variables.name] : freeView()
            if (v instanceof Error) throw v
            return { data: { sbomProfileEditorView: v } }
        })
        return w
    }
    async function copyAs (w: any, name: string) {
        await w.find('[data-testid="sbom-copy"]').trigger('click')
        const input = w.find('[data-testid="sbom-name"] input')
        await input.setValue(name)
        await input.trigger('blur')
        await flushPromises()
    }
    const saveButton = (w: any) => w.find('[data-testid="sbom-save"]')

    it.each([ORG, { scope: 'PERSPECTIVE', objectUuid: 'p1' }, { scope: 'COMPONENT', objectUuid: 'c1' }])(
        'the built-in fda shows its recipe read only: no Save, no Reset, no mode ($scope)', async (at) => {
            const w = await mountFda({}, at)
            expect(w.find('[data-testid="sbom-built-in"]').text()).toContain('fda is the built-in FDA recipe. It cannot be changed.')
            for (const t of ['sbom-save', 'sbom-reset', 'sbom-mode', 'sbom-name']) {
                expect(w.find('[data-testid="' + t + '"]').exists(), t).toBe(false)
            }
            expect(select(w, 'sbom-component-scope').props('value')).toBe('RUNTIME_ONLY')
            for (const f of SBOM_PROFILE_FIELDS) expect(select(w, SELECT_TESTIDS[f]).props('disabled'), f).toBe(true)
            expect(w.find('[data-testid="sbom-source"]').exists()).toBe(false)
            expect(w.find('[data-testid="sbom-effective"]').text()).toBe('In use here: built-in')
            expect(w.find('[data-testid="sbom-built-in"]').text()).toContain(at.scope === 'ORGANIZATION'
                ? 'Choose it in the Regulatory settings of the organization, and of each product that has its own settings.'
                : 'Choose it in the Regulatory settings of this ' + (at.scope === 'COMPONENT' ? 'component' : 'perspective') + '.')
        })

    it('a stored fda row never shows in place of the built-in recipe', async () => {
        const w = await mountWith(fdaView({ stored: profile({ name: 'fda', componentScope: 'ALL' }) }), { ...ORG, name: 'fda' })
        expect(select(w, 'sbom-component-scope').props('value')).toBe('RUNTIME_ONLY')
        expect(w.find('[data-testid="sbom-source"]').text())
            .toBe('A profile of this name is saved for this organization: it is not used, and can be deleted.')
    })

    it('a host that keeps the name after a saved copy gets the built-in view again', async () => {
        const w = await mountFda({ fda: fdaView() })
        await copyAs(w, 'device')
        await select(w, 'sbom-component-scope').vm.$emit('update:value', 'ALL')
        await saveButton(w).trigger('click')
        await flushPromises()
        expect(query.mock.calls.at(-1)![0].variables.name).toBe('fda')
        expect(w.find('[data-testid="sbom-copy"]').exists()).toBe(true)
        expect(select(w, 'sbom-component-scope').props('value')).toBe('RUNTIME_ONLY')
    })

    it('a reader gets no copy button', async () => {
        const w = await mountFda({}, { ...ORG, isWritable: false })
        expect(w.find('[data-testid="sbom-copy"]').exists()).toBe(false)
        expect(w.find('[data-testid="sbom-built-in"]').text()).toBe('fda is the built-in FDA recipe. It cannot be changed.')
    })

    it('a copy keeps the recipe after a name is typed, saves it, and leaves the load to the new name', async () => {
        const w = await mountFda()
        await copyAs(w, 'device')
        expect(select(w, 'sbom-component-scope').props('value')).toBe('RUNTIME_ONLY')
        expect(select(w, 'sbom-component-scope').props('disabled')).toBe(false)
        expect(select(w, 'sbom-support-metadata').props('value')).toBe('INCLUDE')
        mutate.mockResolvedValue({ data: { saveSbomProfile: { name: 'device' } } })
        await saveButton(w).trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: 'o1', scope: 'ORGANIZATION', object: null, name: 'device',
            profile: sbomProfileInput({ ...sbomBuiltInDefaults(), componentScope: 'RUNTIME_ONLY',
                excludedCoverage: ['DEV', 'TEST', 'BUILD_TIME'], supportMetadata: 'INCLUDE' }, 'ORGANIZATION') })
        expect(w.emitted('saved')).toEqual([[{ name: 'device' }]])
        const reads = query.mock.calls.length
        await w.setProps({ name: 'device' })
        await flushPromises()
        expect(query.mock.calls.length).toBe(reads + 1)
        expect(query.mock.calls.at(-1)![0].variables.name).toBe('device')
        expect(w.find('[data-testid="sbom-name"]').exists()).toBe(false)
    })

    it('a copy at a component is saved as an Override', async () => {
        const w = await mountFda({}, { scope: 'COMPONENT', objectUuid: 'c1' })
        await copyAs(w, 'device')
        await saveButton(w).trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables.profile.mode).toBe('OVERRIDE')
    })

    it.each(['default', 'top'])('a copy refuses %s, which resolves here with nothing stored', async (name) => {
        const taken = resolved(name === 'default' ? 'DEFAULT' : 'ORGANIZATION', profile({ name }))
        const w = await mountFda({ [name]: view({ parent: taken, effective: taken }) })
        await copyAs(w, name)
        expect(w.find('[data-testid="sbom-name-taken"]').text()).toBe('This name is already in use: choose another name')
        expect(saveButton(w).attributes('disabled')).toBeDefined()
    })

    it.each([
        ['taken', view()],
        ['unreadable', new Error('down')],
        ['answered with no view', null],
        ['without support disclosure export', freeView({ supportInjection: 'DISABLED' })],
    ])('a copy reads the name again at Save and stops when it is %s', async (_what, then) => {
        const views: Record<string, any> = {}
        const w = await mountFda(views)
        await copyAs(w, 'device')
        views.device = then
        await saveButton(w).trigger('click')
        await flushPromises()
        expect(mutate).not.toHaveBeenCalled()
        expect(select(w, 'sbom-component-scope').props('value')).toBe('RUNTIME_ONLY')
        expect(select(w, 'sbom-support-metadata').props('value')).toBe('INCLUDE')
    })

    it('with support disclosure export off the copy button is disabled, with the reason', async () => {
        const w = await mountWith(fdaView({ supportInjection: 'DISABLED' }), { ...ORG, name: 'fda' })
        expect(w.find('[data-testid="sbom-copy"]').attributes('disabled')).toBeDefined()
        expect(w.find('[data-testid="sbom-copy-reason"]').text())
            .toBe('Turn on Support disclosure export first. A copy saved now would leave out support information.')
    })

    it.each(['fda', 'FDA'])('%s is refused as a new name', async (name) => {
        const w = await mountWith(view(), { ...ORG, name: null })
        await w.find('[data-testid="sbom-name"] input').setValue(name)
        expect(w.find('[data-testid="sbom-name-error"]').text()).toBe('fda is the built-in FDA recipe: choose another name')
        expect(saveButton(w).attributes('disabled')).toBeDefined()
    })

    it('a stored FDA can still be edited', async () => {
        const w = await mountWith(view({ stored: profile({ name: 'FDA' }) }), { ...ORG, name: 'FDA' })
        expect(saveButton(w).attributes('disabled')).toBeUndefined()
    })

    it('default resets to the built-in defaults, with its own text', async () => {
        const parent = resolved('DEFAULT', profile({ name: 'default' }))
        const w = await mountWith(view({ stored: profile({ name: 'default', componentScope: 'RUNTIME_ONLY',
            personalData: 'INCLUDE' }), parent, effective: parent }), { ...ORG, name: 'default' })
        expect(select(w, 'sbom-component-scope').props('value')).toBe('RUNTIME_ONLY')
        expect(w.find('[data-testid="sbom-reset"]').text()).toBe('Reset to built-in defaults')
        await w.find('[data-testid="sbom-reset"]').trigger('click')
        await flushPromises()
        const d: any = sbomBuiltInDefaults()
        for (const f of SBOM_PROFILE_FIELDS) expect(select(w, SELECT_TESTIDS[f]).props('value'), f).toEqual(d[f])
    })

    it('no reset for a stored name whose parent is not found, nor below the organization', async () => {
        const top = await mountWith(view({ stored: profile(), parent: { status: 'NOT_FOUND', source: null,
            sourceObject: null, profile: null, conflictingPerspectives: [] } }), { ...ORG, name: 'top' })
        expect(top.find('[data-testid="sbom-reset"]').exists()).toBe(false)
        const parent = resolved('DEFAULT', profile({ name: 'default' }))
        const component = await mountWith(view({ stored: null, parent, effective: parent }), { name: 'default' })
        expect(component.find('[data-testid="sbom-reset"]').exists()).toBe(false)
    })
})
