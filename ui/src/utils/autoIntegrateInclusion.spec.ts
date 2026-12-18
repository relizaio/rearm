import { describe, expect, it } from 'vitest'
import {
    AutoIntegrateInclusion, INCLUSION_COLUMN_TITLE, INCLUSION_EXCLUDED_TITLE, INCLUSION_HELP_TEXT, INCLUSION_OPTIONS,
    InclusionCellKind, PARTICIPATION_EXCLUDED_TAG, dependencyInputs, effectiveInclusion, inclusionCell, manualEntryOf,
    participationExcluded
} from './autoIntegrateInclusion'

// TPF-404 (T-6100 to T-6104): the per-dependency auto-integrate inclusion setting. The display rule shows a
// missing value as yes; the send rule never puts a value on an entry that has none.

const FIVE_FIELDS = ['uuid', 'branch', 'status', 'release', 'isFollowVersion']

describe('effectiveInclusion and inclusionCell (T-6100, T-6101)', () => {
    it('T-6100 an entry without the value renders as yes; only DISABLED renders as no', () => {
        const yesValues: unknown[] = [undefined, null, '', 'ENABLED', 'SOMETHING_ELSE']
        for (const v of yesValues) {
            expect(effectiveInclusion(v)).toBe(AutoIntegrateInclusion.ENABLED)
            expect(inclusionCell(v, false)).toEqual({ kind: InclusionCellKind.TEXT, label: 'Yes' })
        }
        expect(effectiveInclusion('DISABLED')).toBe(AutoIntegrateInclusion.DISABLED)
        expect(inclusionCell('DISABLED', false)).toEqual({ kind: InclusionCellKind.TAG, label: 'No', title: INCLUSION_EXCLUDED_TITLE })
        expect(INCLUSION_EXCLUDED_TITLE).toBe('Excluded from auto-integrate: new product releases are created without this dependency')
    })

    it('T-6101 editing gives the select for yes and no; the options, the column title and the help text are exact', () => {
        for (const v of ['ENABLED', 'DISABLED']) {
            expect(inclusionCell(v, true)).toEqual({ kind: InclusionCellKind.SELECT })
            expect(inclusionCell(v, false).kind).not.toBe(InclusionCellKind.SELECT)
        }
        expect(INCLUSION_OPTIONS.map((o) => [o.label, o.value])).toEqual([['Yes', 'ENABLED'], ['No', 'DISABLED']])
        expect(INCLUSION_COLUMN_TITLE).toBe('Include in Auto-Integrate')
        expect(INCLUSION_HELP_TEXT).toBe('Status decides how the dependency is matched on instances. Include in Auto-Integrate decides whether new product releases are built with it: with No, the dependency stays on the list and new product releases are created without it. Existing releases are not changed. An Ignored dependency is never included.')
        expect(PARTICIPATION_EXCLUDED_TAG).toBe('Excluded from auto-integrate')
    })
})

describe('dependencyInputs and manualEntryOf (T-6102, T-6103)', () => {
    const entry = (uuid: string, extra: Record<string, unknown> = {}): any => ({
        uuid, branch: 'b-' + uuid, status: 'REQUIRED', release: null, isFollowVersion: false,
        componentDetails: { name: 'name-' + uuid }, releaseDetails: { version: '1.0.0' }, ...extra
    })

    it('T-6102 an entry is sent with its own value, and without the key when it has none', () => {
        const sent = dependencyInputs([
            entry('a', { autoIntegrateInclusion: 'ENABLED' }),
            entry('b', { autoIntegrateInclusion: 'DISABLED' }),
            entry('c'),
            entry('d', { autoIntegrateInclusion: null }),
            entry('e', { autoIntegrateInclusion: 'SOMETHING_ELSE' })
        ]) as Record<string, unknown>[]
        expect(sent[0].autoIntegrateInclusion).toBe('ENABLED')
        expect(sent[1].autoIntegrateInclusion).toBe('DISABLED')
        for (const i of [2, 3, 4]) expect(Object.prototype.hasOwnProperty.call(sent[i], 'autoIntegrateInclusion')).toBe(false)
        expect(Object.keys(sent[0]).sort()).toEqual([...FIVE_FIELDS, 'autoIntegrateInclusion'].sort())
        expect(Object.keys(sent[1]).sort()).toEqual([...FIVE_FIELDS, 'autoIntegrateInclusion'].sort())
        for (const i of [2, 3, 4]) expect(Object.keys(sent[i]).sort()).toEqual([...FIVE_FIELDS].sort())
        expect(sent[0]).toEqual({ uuid: 'a', branch: 'b-a', status: 'REQUIRED', release: null, isFollowVersion: false, autoIntegrateInclusion: 'ENABLED' })
        expect(dependencyInputs(null)).toEqual([])
        expect(dependencyInputs(undefined)).toEqual([])
        expect(dependencyInputs([])).toEqual([])
    })

    it('T-6103 setting no sends the value and leaves the other entries untouched; a no survives an edit; yes is explicit', () => {
        const loaded = () => [
            entry('A', { autoIntegrateInclusion: 'ENABLED' }),
            entry('B', { autoIntegrateInclusion: 'DISABLED' }),
            entry('C', { autoIntegrateInclusion: 'ENABLED' })
        ]
        const value = (list: any[], uuid: string) => (dependencyInputs(list) as any[]).find((d) => d.uuid === uuid).autoIntegrateInclusion

        // (a) A is set to no through the row editor
        const a = loaded()
        a[0] = manualEntryOf({ uuid: 'A', branch: 'b-A', status: 'REQUIRED', release: null, isFollowVersion: false,
            autoIntegrateInclusion: AutoIntegrateInclusion.DISABLED }) as any
        expect([value(a, 'A'), value(a, 'B'), value(a, 'C')]).toEqual(['DISABLED', 'DISABLED', 'ENABLED'])

        // (b) B gets a new status; the editor starts from B's own value
        const b = loaded()
        b[1] = manualEntryOf({ uuid: 'B', branch: 'b-B', status: 'TRANSIENT', release: null, isFollowVersion: false,
            autoIntegrateInclusion: effectiveInclusion(b[1].autoIntegrateInclusion) }) as any
        expect(value(b, 'B')).toBe('DISABLED')
        expect((dependencyInputs(b) as any[])[1].status).toBe('TRANSIENT')

        // (c) B is set back to yes: sent as an explicit ENABLED
        const c = loaded()
        c[1] = manualEntryOf({ uuid: 'B', branch: 'b-B', status: 'REQUIRED', release: null, isFollowVersion: false,
            autoIntegrateInclusion: AutoIntegrateInclusion.ENABLED }) as any
        const sentB = (dependencyInputs(c) as any[])[1]
        expect(Object.prototype.hasOwnProperty.call(sentB, 'autoIntegrateInclusion')).toBe(true)
        expect(sentB.autoIntegrateInclusion).toBe('ENABLED')
    })

    it('manualEntryOf keeps exactly the six fields', () => {
        const built = manualEntryOf({ uuid: 'u', branch: 'b', status: 'JOB', release: 'r', isFollowVersion: true,
            autoIntegrateInclusion: AutoIntegrateInclusion.DISABLED, extra: 'x' } as any)
        expect(Object.keys(built).sort()).toEqual([...FIVE_FIELDS, 'autoIntegrateInclusion'].sort())
    })
})

describe('participationExcluded (T-6104)', () => {
    const fs = (deps: any[], patterns: any[] = []) => ({ dependencies: deps, dependencyPatterns: patterns })
    const dep = (component: string, branch: string, inclusion?: string) => ({
        status: 'REQUIRED', branch, componentDetails: { uuid: component },
        ...(inclusion === undefined ? {} : { autoIntegrateInclusion: inclusion })
    })
    const byComponent = { componentUuid: 'comp-1' }

    it('T-6104 component mode: only a matching manual entry with no excludes', () => {
        expect(participationExcluded(fs([dep('comp-1', 'br-1', 'DISABLED')]), byComponent)).toBe(true)
        expect(participationExcluded(fs([dep('comp-1', 'br-1', 'ENABLED')]), byComponent)).toBe(false)
        expect(participationExcluded(fs([dep('comp-1', 'br-1')]), byComponent)).toBe(false)
        expect(participationExcluded(fs([dep('comp-2', 'br-2', 'DISABLED')]), byComponent)).toBe(false)
        expect(participationExcluded(fs([], [{ pattern: '.*', defaultStatus: 'REQUIRED' }]), byComponent)).toBe(false)
    })

    it('T-6104 branch mode: a no on the entry of that branch excludes, on another branch it does not', () => {
        const featureSet = fs([dep('comp-1', 'br-1', 'DISABLED'), dep('comp-1', 'br-2', 'ENABLED')])
        expect(participationExcluded(featureSet, { branchUuid: 'br-1' })).toBe(true)
        expect(participationExcluded(featureSet, { branchUuid: 'br-2' })).toBe(false)
    })
})
