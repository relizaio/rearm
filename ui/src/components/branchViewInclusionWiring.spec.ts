import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'
import { INCLUSION_COLUMN_TITLE, PARTICIPATION_EXCLUDED_TAG } from '@/utils/autoIntegrateInclusion'

/**
 * TPF-404 (T-6105 to T-6107): the wiring of the per-dependency auto-integrate inclusion setting. BranchView and
 * the store are never mounted in tests, so their sources are read (the branchViewAutoIntegrateWiring.spec.ts
 * idiom); the rules themselves are run in utils/autoIntegrateInclusion.spec.ts. Every cut is first shown to be
 * non-empty, so a renamed definition fails here instead of passing on an empty text.
 */
const read = (rel: string): string => readFileSync(fileURLToPath(new URL(rel, import.meta.url)), 'utf8')
const stripComments = (text: string): string => text
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')

const branchView = read('./BranchView.vue')
const descriptor = parseSfc(branchView).descriptor
const script = stripComments(descriptor.scriptSetup?.content ?? descriptor.script?.content ?? '')
const store = stripComments(read('../store.ts'))
const queries = read('../utils/graphqlQueries.ts')
const participation = read('./FeatureSetParticipation.vue')
const participationHelper = stripComments(read('../utils/featureSetParticipation.ts'))

const FIELD = 'autoIntegrateInclusion'

/** A top-level definition, from its opening to the first line that closes it at column 0 (`}` or `]`). */
function definition (text: string, opening: string, closer: '}' | ']' = '}'): string {
    const at = text.indexOf(opening)
    expect(at, opening).toBeGreaterThan(-1)
    const end = text.indexOf('\n' + closer + '\n', at)
    expect(end, opening).toBeGreaterThan(at)
    const cut = text.slice(at, end + 2)
    expect(cut.length).toBeGreaterThan(opening.length)
    return cut
}
/** The text between the first `start` and the first `stop` after it. */
function between (text: string, start: string, stop: string): string {
    const at = text.indexOf(start)
    expect(at, start).toBeGreaterThan(-1)
    const end = text.indexOf(stop, at + start.length)
    expect(end, stop).toBeGreaterThan(at)
    return text.slice(at, end)
}
const count = (text: string, needle: string): number => text.split(needle).length - 1

describe('BranchView: the Include in Auto-Integrate column and the row editor (T-6105)', () => {
    const table = definition(script, 'const effectiveDepTableFields', ']')

    it('T-6105 the column sits after Status and before Source, and its render calls inclusionCell', () => {
        const status = table.indexOf("title: 'Status',")
        const column = table.indexOf(`key: '${FIELD}',`)
        const source = table.indexOf("title: 'Source',")
        expect(status).toBeGreaterThan(-1)
        expect(column).toBeGreaterThan(status)
        expect(source).toBeGreaterThan(column)
        const cell = table.slice(column, source)
        expect(cell).toContain(`inclusionCell(row.${FIELD}, editingRow.value === row.component?.uuid)`)
        expect(cell).toContain('editingAutoIntegrateInclusion.value')
        const title = table.slice(table.lastIndexOf('title: ', column), column)
        expect(title).toContain('INCLUSION_COLUMN_TITLE')
        expect(title).toContain('INCLUSION_HELP_TEXT')
    })

    it('T-6105 startEdit loads the row\'s own value; cancelEdit and applyEdit reset it', () => {
        expect(definition(script, 'const startEdit = ')).toContain(`editingAutoIntegrateInclusion.value = effectiveInclusion(row.${FIELD})`)
        for (const opening of ['const cancelEdit = ', 'const applyEdit = ']) {
            expect(definition(script, opening), opening).toContain('editingAutoIntegrateInclusion.value = AutoIntegrateInclusion.ENABLED')
        }
    })

    it('T-6105 applyEditSilent builds the entry with manualEntryOf and writes the effective row\'s value', () => {
        const apply = definition(script, 'const applyEditSilent = ')
        expect(apply).toContain('manualEntryOf({')
        expect(between(apply, 'manualEntryOf({', '})')).toContain(`${FIELD}: editingAutoIntegrateInclusion.value`)
        expect(apply).toContain(`.effectiveDependencies[effectiveDepIndex].${FIELD} = editingAutoIntegrateInclusion.value`)
    })

    it('T-6105 addedComponent gives the pushed entry and the pushed row an explicit ENABLED', () => {
        const added = definition(script, 'const addedComponent = ')
        expect(added).toContain(`modifiedBranch.value.dependencies.push({ ...component, ${FIELD}: AutoIntegrateInclusion.ENABLED })`)
        const row = between(added, 'modifiedBranch.value.effectiveDependencies.push({', '})')
        expect(row).toContain(`${FIELD}: AutoIntegrateInclusion.ENABLED,`)
    })
})

describe('a pattern entry has no control and sends no value (T-6106)', () => {
    it('T-6106 the pattern table, the preview table, previewPattern and the pattern map name neither the field nor the title', () => {
        const cuts = [
            definition(script, 'const patternTableFields', ']'),
            definition(script, 'const previewTableFields', ']'),
            definition(script, 'const previewPattern = '),
            between(store, 'dependencyPatterns = brProps.dependencyPatterns.map(', '})')
        ]
        for (const cut of cuts) {
            expect(cut).not.toContain(FIELD)
            expect(cut).not.toContain(INCLUSION_COLUMN_TITLE)
            expect(cut).not.toContain('INCLUSION_')
        }
    })
})

describe('the store, the documents and the participation table (T-6107)', () => {
    it('T-6107 updateBranch builds dependencies through dependencyInputs, not an inline map', () => {
        const update = between(store, 'async updateBranch (context: any, brProps: any) {', 'const branchUpdObject')
        expect(update).toContain('dependencyInputs(brProps.dependencies)')
        expect(update).not.toContain('brProps.dependencies.map(')
    })

    it('T-6107 the branch documents and both participation documents select the field, and nothing else does', () => {
        const branchData = between(queries, 'const BRANCH_GQL_DATA = `', '`\n')
        expect(between(branchData, '    dependencies {', '\n    }')).toContain(FIELD)
        expect(between(branchData, '    effectiveDependencies {', '\n    }')).toContain(FIELD)
        expect(between(queries, 'const FEATURE_SET_PARTICIPATION_OF_COMPONENT_GQL', '}`')).toContain(FIELD)
        expect(between(queries, 'const FEATURE_SET_PARTICIPATION_OF_BRANCH_GQL', '}`')).toContain(FIELD)
        expect(count(queries, FIELD)).toBe(4)
    })

    it('T-6107 the participation component renders the exported tag text from the row the server returned', () => {
        expect(participation).toContain('PARTICIPATION_EXCLUDED_TAG')
        expect(participation).not.toContain('participationExcluded(')
        expect(participationHelper).toContain(`item.${FIELD} === AutoIntegrateInclusion.DISABLED`)
        expect(PARTICIPATION_EXCLUDED_TAG).toBe('Excluded from auto-integrate')
    })
})
