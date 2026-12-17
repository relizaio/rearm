import { describe, it, expect } from 'vitest'
import {
    matchTooltipView, MatchRowKind, MatchRowMark, type MatchTooltipInput, type MatchTooltipRow,
    EMPTY_LIST_TEXT, MATCHED_ANOTHER_RELEASE_TEXT, NOT_LISTED_LABEL, NO_VERSION, NOTE_JOB_WAITING, NOTE_TRANSIENT_CROSS,
    ROWS_DO_NOT_SHOW_CAUSE_TEXT
} from './instanceMatchTooltip'

/**
 * The rows of the match tooltip of a planned product on the instance view (TPF-402): plain objects
 * in, the view out. Components are named by letters; a release is `<component>@<version>`.
 */

const NS = 'prod'
const TARGET = 'target-release'
const OTHER = 'another-release'

const COMPONENT_NAMES: Record<string, string> = { a: 'api', b: 'backend', c: 'cache', j: 'cron-job', i: 'ignored-ui', x: 'extra', y: 'sidecar' }

function release (component: string, version: string, name: string | null = COMPONENT_NAMES[component]) {
    return { uuid: `${component}@${version}`, version, componentDetails: { uuid: component, name } }
}
const part = (component: string, version: string) => ({ release: `${component}@${version}`, releaseDetails: release(component, version) })
const deployedIn = (namespace: string, component: string, version: string, partOf?: string) =>
    ({ namespace, partOf, releaseDetails: release(component, version) })
const deployed = (component: string, version: string, partOf?: string) => deployedIn(NS, component, version, partOf)
const entry = (component: string, status: string, name: string | null = COMPONENT_NAMES[component]) =>
    ({ uuid: component, status, componentDetails: name === null ? null : { name } })

function view (input: MatchTooltipInput) {
    return matchTooltipView({ namespace: NS, ...input })
}
function rowOf (rows: MatchTooltipRow[], component: string): MatchTooltipRow {
    const found = rows.filter((r) => r.componentUuid === component)
    expect(found, component).toHaveLength(1)
    return found[0]
}
const notMatching = { matchedRelease: null, targetRelease: TARGET }
const targetMatched = { matchedRelease: TARGET, targetRelease: TARGET }
const onAnother = { matchedRelease: OTHER, targetRelease: TARGET }

describe('the match tooltip draws the parts off the dependency list (TPF-402)', () => {
    it('T-5980 a part of the target off the list, not deployed, is a NOT LISTED row with a cross', () => {
        const v = view({ ...notMatching, dependencies: [entry('a', 'REQUIRED')], targetParts: [part('a', '1'), part('x', '3')], deployed: [deployed('a', '1')] })
        const row = rowOf(v.rows, 'x')
        expect(row.kind).toBe(MatchRowKind.NOT_LISTED)
        expect(row.mark).toBe(MatchRowMark.CROSS)
        expect(row.label).toBe(NOT_LISTED_LABEL)
        expect(row.note).toContain('required: not on the dependency list')
        expect(row.target).toBe('3')
        expect(row.actual).toBe(NO_VERSION)
        expect(row.name).toBe('extra')
    })

    it('T-5981 the same part deployed at the target release ticks; elsewhere or at another release it crosses', () => {
        const base = { ...notMatching, dependencies: [entry('a', 'REQUIRED')], targetParts: [part('a', '1'), part('x', '3')] }
        const a = rowOf(view({ ...base, deployed: [deployed('a', '1'), deployed('x', '3')] }).rows, 'x')
        expect(a.mark).toBe(MatchRowMark.TICK)
        expect(a.note).toBe(' (required: not on the dependency list)')
        const b = rowOf(view({ ...base, deployed: [deployed('a', '1'), deployedIn('staging', 'x', '3')] }).rows, 'x')
        expect(b.mark).toBe(MatchRowMark.CROSS)
        expect(b.actual).toBe(NO_VERSION)
        const c = rowOf(view({ ...base, deployed: [deployed('a', '1'), deployed('x', '4')] }).rows, 'x')
        expect(c.mark).toBe(MatchRowMark.CROSS)
        expect(c.actual).toBe('4')
    })
})

describe('the extra line under Not matching (TPF-402)', () => {
    it('T-5982 no cross under Not matching gives the line; a cross or a Matching header does not', () => {
        const dependencies = [entry('a', 'REQUIRED'), entry('i', 'IGNORED'), entry('j', 'JOB'), entry('b', 'REQUIRED')]
        const targetParts = [part('a', '1'), part('i', '1'), part('j', '1')]
        const noCross = [deployed('a', '1'), deployed('i', '2'), deployed('j', '2')]
        const first = view({ ...notMatching, dependencies, targetParts, deployed: noCross })
        expect(first.rows.map((r) => r.mark)).toEqual([MatchRowMark.TICK, MatchRowMark.WAITING, MatchRowMark.NONE, MatchRowMark.NONE])
        expect(first.extraLine).toBe(ROWS_DO_NOT_SHOW_CAUSE_TEXT)

        const withCross = view({ ...notMatching, dependencies, targetParts, deployed: [deployed('a', '2'), deployed('i', '2'), deployed('j', '2')] })
        expect(withCross.rows.some((r) => r.mark === MatchRowMark.CROSS)).toBe(true)
        expect(withCross.extraLine).toBeNull()

        expect(view({ ...targetMatched, dependencies, targetParts, deployed: noCross }).extraLine).toBeNull()
    })
})

describe('the names and marks of listed entries (TPF-402)', () => {
    it('T-5983 an entry with a release on neither side has its own name, no mark and a note', () => {
        for (const status of ['REQUIRED', 'TRANSIENT', 'JOB']) {
            const row = rowOf(view({ ...notMatching, dependencies: [entry('c', status)], targetParts: [], deployed: [] }).rows, 'c')
            expect(row.name, status).toBe('cache')
            expect(row.mark, status).toBe(MatchRowMark.NONE)
            expect(row.note, status).toBe(' (not in the target, not deployed)')
        }
    })

    it('T-5984 without the entry name the row is named by the target, the deployed release, the uuid; the entry name wins', () => {
        const dependencies = [entry('a', 'REQUIRED', null), { uuid: 'b', status: 'REQUIRED' }, entry('c', 'REQUIRED', null), entry('y', 'REQUIRED', 'sidecar-entry')]
        const v = view({ ...notMatching, dependencies, targetParts: [part('a', '1'), part('y', '1')], deployed: [deployed('b', '1')] })
        expect(rowOf(v.rows, 'a').name).toBe('api')
        expect(rowOf(v.rows, 'b').name).toBe('backend')
        expect(rowOf(v.rows, 'c').name).toBe('c')
        expect(rowOf(v.rows, 'y').name).toBe('sidecar-entry')
    })

    it('T-5985 an IGNORED entry is greyed, without a mark, and does not hide the extra line', () => {
        const v = view({ ...notMatching, dependencies: [entry('a', 'REQUIRED'), entry('i', 'IGNORED')], targetParts: [part('a', '1'), part('i', '1')], deployed: [deployed('a', '1'), deployed('i', '2')] })
        const row = rowOf(v.rows, 'i')
        expect(row.kind).toBe(MatchRowKind.IGNORED)
        expect(row.greyed).toBe(true)
        expect(row.mark).toBe(MatchRowMark.NONE)
        expect(row.label).toBe('IGNORED')
        expect(row.note).toBe(' (ignored: not compared)')
        expect(row.actual).toBe('2')
        expect(row.target).toBe('1')
        expect(v.extraLine).toBe(ROWS_DO_NOT_SHOW_CAUSE_TEXT)
    })
})

describe('two deployed releases of one component (TPF-402)', () => {
    const dependencies = [entry('a', 'REQUIRED'), entry('c', 'TRANSIENT'), entry('j', 'JOB'), entry('b', 'REQUIRED')]
    const targetParts = [part('a', '1'), part('c', '1'), part('j', '1'), part('b', '1'), part('x', '1')]
    const twice = (labels: [string?, string?] = []) => [
        deployed('a', '1', labels[0]), deployed('a', '2', labels[1]),
        deployed('c', '1', labels[0]), deployed('c', '2', labels[1]),
        deployed('j', '1', labels[0]), deployed('j', '2', labels[1]),
        deployed('x', '1', labels[0]), deployed('x', '2', labels[1]),
        deployed('b', '1', labels[0]), deployed('b', '1', labels[1])
    ]

    function expectWholeNamespace (v: ReturnType<typeof view>) {
        for (const component of ['a', 'c', 'x']) {
            const row = rowOf(v.rows, component)
            expect(row.actual, component).toBe('1, 2')
            expect(row.note, component).toContain('2 releases deployed')
            expect(row.mark, component).toBe(MatchRowMark.CROSS)
        }
        const job = rowOf(v.rows, 'j')
        expect(job.mark).toBe(MatchRowMark.WAITING)
        expect(job.actual).toBe('1, 2')
        expect(job.note).toBe(` (2 releases deployed; ${NOTE_JOB_WAITING})`)
        expect(rowOf(v.rows, 'b').mark).toBe(MatchRowMark.TICK)
        expect(rowOf(v.rows, 'b').actual).toBe('1')
    }

    function expectJudgedOnTheMatch (v: ReturnType<typeof view>) {
        expect(v.rows.some((r) => r.mark === MatchRowMark.CROSS)).toBe(false)
        for (const component of ['a', 'c', 'x', 'b']) expect(rowOf(v.rows, component).mark, component).toBe(MatchRowMark.TICK)
        expect(rowOf(v.rows, 'a').actual).toBe('1')
        expect(rowOf(v.rows, 'a').note).toBe(' (other releases in the namespace: 2)')
        expect(rowOf(v.rows, 'x').note).toBe(' (required: not on the dependency list; other releases in the namespace: 2)')
        const job = rowOf(v.rows, 'j')
        expect(job.mark).toBe(MatchRowMark.WAITING)
        expect(job.note).toBe(` (2 releases deployed; ${NOTE_JOB_WAITING})`)
    }

    it('T-5986 (a) under Not matching both versions and a cross; a release reported twice counts once', () => {
        expectWholeNamespace(view({ ...notMatching, dependencies, targetParts, deployed: twice() }))
    })

    it('T-5986 (b) Matching on another release whose parts are the target ones: no cross, the other release a note', () => {
        expectJudgedOnTheMatch(view({ ...onAnother, dependencies, targetParts, matchedParts: targetParts, deployed: twice() }))
    })

    it('T-5986 (c) the target matched with the two releases under different part-of labels: no cross', () => {
        expectJudgedOnTheMatch(view({ ...targetMatched, dependencies, targetParts, deployed: twice(['one', 'two']) }))
    })

    it('T-5986 (d) Matching on another release with the matched parts null or missing falls back to the whole namespace', () => {
        expectWholeNamespace(view({ ...onAnother, dependencies, targetParts, matchedParts: null, deployed: twice() }))
        expectWholeNamespace(view({ ...onAnother, dependencies, targetParts, deployed: twice() }))
    })
})

describe('the rows of today (TPF-402)', () => {
    it('T-5987 REQUIRED, TRANSIENT and JOB rows keep their marks, with the new TRANSIENT note', () => {
        const dependencies = [entry('a', 'REQUIRED'), entry('b', 'REQUIRED'), entry('c', 'REQUIRED'), entry('y', 'REQUIRED')]
        const req = view({ ...notMatching, dependencies, targetParts: [part('a', '1'), part('b', '1'), part('c', '1')], deployed: [deployed('a', '1'), deployed('b', '2'), deployed('y', '1')] })
        expect(['a', 'b', 'c', 'y'].map((c) => rowOf(req.rows, c).mark)).toEqual([MatchRowMark.TICK, MatchRowMark.CROSS, MatchRowMark.CROSS, MatchRowMark.CROSS])

        const tr = view({ ...notMatching, dependencies: [entry('a', 'TRANSIENT'), entry('b', 'TRANSIENT'), entry('j', 'JOB')], targetParts: [part('a', '1'), part('b', '1'), part('j', '1')], deployed: [deployed('b', '2'), deployed('j', '2')] })
        expect(rowOf(tr.rows, 'a').mark).toBe(MatchRowMark.TICK)
        expect(rowOf(tr.rows, 'b').mark).toBe(MatchRowMark.CROSS)
        expect(rowOf(tr.rows, 'b').note).toBe(` (${NOTE_TRANSIENT_CROSS})`)
        expect(rowOf(tr.rows, 'b').label).toBe('TRANSIENT')
        expect(rowOf(tr.rows, 'j').mark).toBe(MatchRowMark.WAITING)
        expect(rowOf(tr.rows, 'j').note).toBe(` (${NOTE_JOB_WAITING})`)
        expect(rowOf(tr.rows, 'j').label).toBe('JOB')
        expect(rowOf(req.rows, 'a').label).toBe('')
    })

    it('T-5988 rows in the order listed, NOT LISTED, IGNORED; an empty list keeps its line and the NOT LISTED row', () => {
        const v = view({ ...notMatching, dependencies: [entry('a', 'REQUIRED'), entry('i', 'IGNORED'), entry('c', 'TRANSIENT')], targetParts: [part('a', '1'), part('x', '1')], deployed: [] })
        expect(v.rows.map((r) => r.kind)).toEqual([MatchRowKind.REQUIRED, MatchRowKind.TRANSIENT, MatchRowKind.NOT_LISTED, MatchRowKind.IGNORED])
        expect(v.emptyListText).toBeNull()
        const empty = view({ ...notMatching, dependencies: [], targetParts: [part('x', '1')], deployed: [] })
        expect(empty.emptyListText).toBe(EMPTY_LIST_TEXT)
        expect(empty.rows.map((r) => r.kind)).toEqual([MatchRowKind.NOT_LISTED])
    })

    it('T-5989 the header keeps its logic', () => {
        const matching = view({ matchedRelease: OTHER })
        expect(matching.headerText).toBe('Matching')
        expect(matching.matching).toBe(true)
        expect(view({ matchedRelease: null }).headerText).toBe('Not matching')
        const since = view({ matchedRelease: OTHER, notMatchingSince: '2026-12-01T10:00:00Z' })
        expect(since.headerText.startsWith('Not matching since ')).toBe(true)
        expect(since.matching).toBe(false)
    })
})

describe('under Matching on the target (TPF-402)', () => {
    it('T-5992 another release beside the target one is a note, whatever the part-of labels', () => {
        const dependencies = [entry('a', 'REQUIRED'), entry('c', 'TRANSIENT')]
        const targetParts = [part('a', '1'), part('c', '1'), part('x', '1')]
        const runs = [['one', 'two'], ['one', 'one'], [undefined, undefined]].map(([l1, l2]) => view({
            ...targetMatched, dependencies, targetParts,
            deployed: [deployed('a', '1', l1), deployed('a', '2', l2), deployed('c', '1', l1), deployed('c', '2', l2), deployed('x', '1', l1), deployed('x', '2', l2)]
        }))
        for (const component of ['a', 'c', 'x']) {
            const row = rowOf(runs[0].rows, component)
            expect(row.mark, component).toBe(MatchRowMark.TICK)
            expect(row.actual, component).toBe('1')
            expect(row.note, component).not.toContain('releases deployed')
        }
        expect(rowOf(runs[0].rows, 'a').note).toBe(' (other releases in the namespace: 2)')
        expect(rowOf(runs[0].rows, 'x').note).toBe(' (required: not on the dependency list; other releases in the namespace: 2)')
        expect(runs[1]).toEqual(runs[0])
        expect(runs[2]).toEqual(runs[0])
        expect(runs[0].extraLine).toBeNull()
    })

    it('T-5993 entries without a target part, TRANSIENT, JOB and IGNORED under a matched target', () => {
        const v = view({
            ...targetMatched,
            dependencies: [entry('a', 'REQUIRED'), entry('b', 'TRANSIENT'), entry('c', 'TRANSIENT'), entry('j', 'JOB'), entry('i', 'IGNORED')],
            targetParts: [part('c', '1'), part('j', '1'), part('i', '1')],
            deployed: [deployed('a', '5'), deployed('b', '6'), deployed('c', '2'), deployed('j', '2'), deployed('i', '2')]
        })
        for (const [component, version] of [['a', '5'], ['b', '6']]) {
            const row = rowOf(v.rows, component)
            expect(row.mark, component).toBe(MatchRowMark.NONE)
            expect(row.actual, component).toBe(NO_VERSION)
            expect(row.note, component).toBe(` (not in the target; other releases in the namespace: ${version})`)
        }
        const transient = rowOf(v.rows, 'c')
        expect(transient.mark).toBe(MatchRowMark.TICK)
        expect(transient.actual).toBe(NO_VERSION)
        expect(transient.note).toBe(' (other releases in the namespace: 2)')
        const job = rowOf(v.rows, 'j')
        expect(job.mark).toBe(MatchRowMark.WAITING)
        expect(job.actual).toBe('2')
        expect(job.note).toBe(` (${NOTE_JOB_WAITING})`)
        const ignored = rowOf(v.rows, 'i')
        expect([ignored.greyed, ignored.mark, ignored.actual, ignored.target]).toEqual([true, MatchRowMark.NONE, '2', '1'])
        expect(v.rows.some((r) => r.mark === MatchRowMark.CROSS)).toBe(false)
    })

    it('T-5994 the edges of a matched target', () => {
        // (a) the target part not deployed while another release is: the kept cross
        const a = view({ ...targetMatched, dependencies: [entry('a', 'REQUIRED')], targetParts: [part('a', '1'), part('x', '1')], deployed: [deployed('a', '2'), deployed('x', '2')] })
        for (const component of ['a', 'x']) {
            const row = rowOf(a.rows, component)
            expect(row.mark, component).toBe(MatchRowMark.CROSS)
            expect(row.actual, component).toBe(NO_VERSION)
            expect(row.note, component).toContain('other releases in the namespace: 2')
        }
        // (b), (c), (d): judged on the whole namespace
        const rows9393 = { dependencies: [entry('a', 'REQUIRED'), entry('c', 'TRANSIENT')], targetParts: [part('c', '1')], deployed: [deployed('a', '5'), deployed('c', '2')] }
        const edges = [
            view({ ...onAnother, ...rows9393 }),
            view({ ...targetMatched, notMatchingSince: '2026-12-01T10:00:00Z', ...rows9393 }),
            view({ matchedRelease: null, targetRelease: null, ...rows9393 }),
            view({ matchedRelease: '', targetRelease: '', ...rows9393 })
        ]
        for (const v of edges) {
            expect(rowOf(v.rows, 'a').mark).toBe(MatchRowMark.CROSS)
            expect(rowOf(v.rows, 'a').actual).toBe('5')
            expect(rowOf(v.rows, 'c').mark).toBe(MatchRowMark.CROSS)
            expect(rowOf(v.rows, 'c').actual).toBe('2')
            for (const row of v.rows) expect(row.note).not.toContain('other releases')
        }
    })
})

describe('under Matching on another release than the target (TPF-402)', () => {
    it('T-5995 a newer release that differs only in its job part: ticks, notes and the second line', () => {
        const dependencies = [entry('a', 'REQUIRED'), entry('b', 'REQUIRED'), entry('j', 'JOB')]
        const targetParts = [part('a', '1'), part('b', '1'), part('j', '1')]
        const matchedParts = [part('a', '1'), part('b', '1'), part('j', '2')]
        const run = (l1?: string, l2?: string) => view({
            ...onAnother, dependencies, targetParts, matchedParts,
            deployed: [deployed('a', '1', l1), deployed('b', '1', l1), deployed('j', '1', l1), deployed('a', '7', l2)]
        })
        const v = run('one', 'two')
        expect(v.rows.some((r) => r.mark === MatchRowMark.CROSS)).toBe(false)
        expect(rowOf(v.rows, 'a')).toMatchObject({ mark: MatchRowMark.TICK, actual: '1', note: ' (other releases in the namespace: 7)' })
        expect(rowOf(v.rows, 'b')).toMatchObject({ mark: MatchRowMark.TICK, note: '' })
        expect(rowOf(v.rows, 'j')).toMatchObject({ mark: MatchRowMark.TICK, actual: '1', target: '1', note: ' (in the matched release: 2)' })
        expect(v.extraLine).toBe(MATCHED_ANOTHER_RELEASE_TEXT)
        expect(run()).toEqual(v)
    })

    it('T-5996 the rows where the matched release and the target differ', () => {
        const matched = (input: MatchTooltipInput) => view({ ...onAnother, ...input })
        const a = matched({ dependencies: [entry('a', 'REQUIRED')], targetParts: [part('a', '1')], matchedParts: [part('a', '2')], deployed: [deployed('a', '1'), deployed('a', '2')] })
        expect(rowOf(a.rows, 'a')).toMatchObject({ mark: MatchRowMark.CROSS, actual: '2', target: '1', note: ' (other releases in the namespace: 1)' })
        expect(a.extraLine).toBeNull()

        const b = matched({ dependencies: [], targetParts: [part('x', '1')], matchedParts: [part('x', '2')], deployed: [deployed('x', '2')] })
        const bRow = rowOf(b.rows, 'x')
        expect(bRow).toMatchObject({ mark: MatchRowMark.CROSS, actual: '2' })
        expect(bRow.note.startsWith(' (required: not on the dependency list')).toBe(true)
        expect(b.extraLine).toBeNull()

        const c = matched({ dependencies: [entry('a', 'REQUIRED')], targetParts: [part('a', '1')], matchedParts: [], deployed: [deployed('a', '1')] })
        expect(rowOf(c.rows, 'a')).toMatchObject({ mark: MatchRowMark.CROSS, actual: NO_VERSION, note: ' (not in the matched release; other releases in the namespace: 1)' })
        expect(c.extraLine).toBeNull()

        const d = matched({ dependencies: [entry('a', 'REQUIRED')], targetParts: [], matchedParts: [part('a', '2')], deployed: [deployed('a', '2')] })
        expect(rowOf(d.rows, 'a')).toMatchObject({ mark: MatchRowMark.CROSS, actual: '2', target: NO_VERSION })
        expect(d.extraLine).toBeNull()

        const e = matched({ dependencies: [], targetParts: [part('x', '1')], matchedParts: [part('x', '1'), part('y', '4')], deployed: [deployed('x', '1'), deployed('y', '4')] })
        expect(e.rows.map((r) => r.componentUuid)).toEqual(['x', 'y'])
        expect(rowOf(e.rows, 'y')).toMatchObject({
            kind: MatchRowKind.NOT_LISTED, mark: MatchRowMark.CROSS, name: 'sidecar', actual: '4', target: NO_VERSION,
            note: ' (required: not on the dependency list)'
        })
        expect(e.extraLine).toBeNull()
    })

    it('T-5997 a TRANSIENT entry under Matching on another release', () => {
        const run = (targetParts: any[], matchedParts: any[], dep: any[]) =>
            rowOf(view({ ...onAnother, dependencies: [entry('c', 'TRANSIENT')], targetParts, matchedParts, deployed: dep }).rows, 'c')
        expect(run([part('c', '1')], [part('c', '1')], [deployed('c', '1'), deployed('c', '2')]))
            .toMatchObject({ mark: MatchRowMark.TICK, actual: '1', note: ' (other releases in the namespace: 2)' })
        expect(run([part('c', '1')], [part('c', '2')], [deployed('c', '2')]))
            .toMatchObject({ mark: MatchRowMark.CROSS, actual: '2', note: ` (${NOTE_TRANSIENT_CROSS})` })
        expect(run([part('c', '1')], [part('c', '2')], []))
            .toMatchObject({ mark: MatchRowMark.TICK, actual: NO_VERSION, note: ' (in the matched release: 2)' })
        expect(run([part('c', '1')], [part('c', '2')], [deployed('c', '3')]))
            .toMatchObject({ mark: MatchRowMark.TICK, actual: NO_VERSION, note: ' (in the matched release: 2; other releases in the namespace: 3)' })
        expect(run([part('c', '1')], [], []))
            .toMatchObject({ mark: MatchRowMark.TICK, note: ' (not in the matched release)' })
        expect(run([], [part('c', '2')], [deployed('c', '2')]))
            .toMatchObject({ mark: MatchRowMark.CROSS, actual: '2', target: NO_VERSION })
        expect(run([], [], [deployed('c', '5')]))
            .toMatchObject({ mark: MatchRowMark.NONE, note: ' (not in the target; other releases in the namespace: 5)' })
    })

    it('T-5998 JOB and IGNORED entries are judged on the whole namespace, the matched part a note', () => {
        const run = (status: string, targetParts: any[], matchedParts: any[], dep: any[]) => {
            const v = view({ ...onAnother, dependencies: [entry('j', status)], targetParts, matchedParts, deployed: dep })
            expect(v.rows.some((r) => r.mark === MatchRowMark.CROSS)).toBe(false)
            return rowOf(v.rows, 'j')
        }
        expect(run('JOB', [part('j', '1')], [part('j', '2')], [deployed('j', '1')]))
            .toMatchObject({ mark: MatchRowMark.TICK, note: ' (in the matched release: 2)' })
        expect(run('JOB', [part('j', '1')], [part('j', '2')], [deployed('j', '2')]))
            .toMatchObject({ mark: MatchRowMark.WAITING, actual: '2', note: ` (in the matched release: 2; ${NOTE_JOB_WAITING})` })
        expect(run('JOB', [part('j', '1')], [], [deployed('j', '3')]))
            .toMatchObject({ mark: MatchRowMark.WAITING, note: ` (not in the matched release; ${NOTE_JOB_WAITING})` })
        expect(run('IGNORED', [part('j', '1')], [part('j', '2')], [deployed('j', '1')]))
            .toMatchObject({ greyed: true, mark: MatchRowMark.NONE, note: ' (ignored: not compared; in the matched release: 2)' })
        // (e) the matched part is the target one: no note names the matched release
        for (const [status, dep] of [['JOB', [deployed('j', '1')]], ['JOB', [deployed('j', '2')]], ['IGNORED', [deployed('j', '1')]]] as const) {
            expect(run(status, [part('j', '1')], [part('j', '1')], [...dep]).note).not.toContain('matched release')
        }
    })

    it('T-5999 the second line and the edges of the state', () => {
        const base = { ...onAnother, dependencies: [entry('a', 'REQUIRED')], targetParts: [part('a', '1')], deployed: [deployed('a', '1')] }
        const a = view({ ...base, matchedParts: [part('a', '1')] })
        expect(a.extraLine).toBe(MATCHED_ANOTHER_RELEASE_TEXT)
        expect(MATCHED_ANOTHER_RELEASE_TEXT).not.toBe(ROWS_DO_NOT_SHOW_CAUSE_TEXT)
        expect(view({ ...base, matchedParts: [part('a', '2')], deployed: [deployed('a', '2')] }).extraLine).toBeNull()
        expect(view({ ...base, ...targetMatched }).extraLine).toBeNull()
        expect(view({ ...base, matchedParts: null }).extraLine).toBeNull()
        expect(view({ ...base, matchedParts: undefined }).extraLine).toBeNull()

        const e = view({ ...base, matchedParts: [] })
        expect(rowOf(e.rows, 'a').mark).toBe(MatchRowMark.CROSS)
        expect(rowOf(e.rows, 'a').note).toContain('not in the matched release')
        expect(e.extraLine).toBeNull()

        for (const targetRelease of [null, '']) {
            const f = view({ matchedRelease: OTHER, targetRelease, dependencies: [entry('a', 'REQUIRED')], targetParts: [], matchedParts: [part('a', '2')], deployed: [deployed('a', '2'), deployed('a', '3')] })
            const row = rowOf(f.rows, 'a')
            expect(row).toMatchObject({ mark: MatchRowMark.CROSS, actual: '2' })
            expect(row.note).toContain('other releases in the namespace: 3')
            expect(row.note).not.toContain('releases deployed')
            expect(f.extraLine).toBeNull()
        }
    })

    it('T-6000 the matched part not deployed in the plan namespace', () => {
        const a = view({ ...onAnother, dependencies: [entry('a', 'REQUIRED')], targetParts: [part('a', '1')], matchedParts: [part('a', '1')], deployed: [deployed('a', '2')] })
        expect(rowOf(a.rows, 'a')).toMatchObject({ mark: MatchRowMark.CROSS, actual: NO_VERSION, note: ' (other releases in the namespace: 2)' })
        const b = view({ ...onAnother, dependencies: [entry('a', 'REQUIRED')], targetParts: [part('a', '1')], matchedParts: [part('a', '2')], deployed: [deployedIn('staging', 'a', '2'), deployed('a', '1')] })
        expect(rowOf(b.rows, 'a')).toMatchObject({ mark: MatchRowMark.CROSS, actual: NO_VERSION, note: ' (in the matched release: 2; other releases in the namespace: 1)' })
    })

    it('a NOT LISTED part of the matched release alone, not deployed, is a cross; a part without release details is skipped', () => {
        const v = view({ ...onAnother, dependencies: [entry('a', 'REQUIRED')], targetParts: [part('a', '1')],
            matchedParts: [part('a', '1'), part('y', '4'), { release: 'z@1', releaseDetails: null }], deployed: [deployed('a', '1')] })
        expect(v.rows.map((r) => r.componentUuid)).toEqual(['a', 'y'])
        expect(rowOf(v.rows, 'y')).toMatchObject({ mark: MatchRowMark.CROSS, actual: NO_VERSION, target: NO_VERSION })
    })
})
