import { describe, expect, it, vi } from 'vitest'
import { readFileSync } from 'fs'
import { join } from 'path'
import { Kind, type DocumentNode, type FieldNode, type SelectionSetNode } from 'graphql'

// TPF-333 T-2653 (design TPF-308 S12, S16): the release page carries the References tab, and the two
// release documents serve the component's identifiers the tab reads to decide a document release.
// ReleaseView.vue is too large to mount here; its template is checked in its source text.
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))

const { default: graphqlQueries } = await import('@/utils/graphqlQueries')
const source = readFileSync(join(process.cwd(), 'src/components/ReleaseView.vue'), 'utf8')

const fieldsOf = (set: SelectionSetNode | undefined): FieldNode[] =>
    (set?.selections ?? []).filter((s): s is FieldNode => s.kind === Kind.FIELD)
const child = (field: FieldNode | undefined, name: string) => fieldsOf(field?.selectionSet).find(f => f.name.value === name)

/** The release's own componentDetails selection of a single release document. */
function releaseComponentDetails (doc: DocumentNode): FieldNode | undefined {
    const op = doc.definitions.find(d => d.kind === Kind.OPERATION_DEFINITION) as any
    const root = fieldsOf(op?.selectionSet)[0]
    return child(root, 'componentDetails')
}

describe('the References tab on the release page (T-2653)', () => {
    it('is a tab pane holding the panel bound to the page', () => {
        const pane = source.match(/<n-tab-pane name="references" tab="References" data-testid="release-references-tab">([\s\S]*?)<\/n-tab-pane>/)
        expect(pane).not.toBeNull()
        const panel = pane![1]
        expect(panel).toContain('<release-references-panel')
        expect(panel).toContain(':release-uuid="releaseUuid"')
        expect(panel).toContain(':org-uuid="updatedRelease.orgDetails.uuid"')
        expect(panel).toContain(':component="updatedRelease.componentDetails"')
        expect(panel).toContain(':writable="isWritable"')
        expect(source).toContain("import ReleaseReferencesPanel from '@/components/ReleaseReferencesPanel.vue'")
    })

    it('comes after Part of Products', () => {
        expect(source.indexOf('name="references"')).toBeGreaterThan(source.indexOf('name="partOfProducts"'))
    })

    it('reads the identifiers from both single release documents', () => {
        for (const doc of [graphqlQueries.SingleReleaseGql, graphqlQueries.SingleReleaseProductGql]) {
            const details = releaseComponentDetails(doc)
            expect(details).toBeDefined()
            const ids = child(details, 'identifiers')
            expect(ids).toBeDefined()
            expect(fieldsOf(ids!.selectionSet).map(f => f.name.value)).toEqual(['idType', 'idValue'])
        }
    })
})
