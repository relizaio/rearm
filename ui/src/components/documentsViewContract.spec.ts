// The BOARD_DOCUMENT component view and the lists (task 36d0549e), checked in the views' sources: the
// components are too large to mount here, and these are the lines the design names.
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const src = (f: string) => readFileSync(resolve(__dirname, f), 'utf8')

describe('documents view contract', () => {
    it('ComponentView shows the document panel and hides the software ones for a BOARD_DOCUMENT component', () => {
        const cv = src('ComponentView.vue')
        // The panel sits below the component's title (RD2-24 run 1, T-2), and a document shows no charts.
        const panel = cv.indexOf('<document-component-panel v-if="isDocument"')
        expect(panel).toBeGreaterThan(cv.indexOf('<h5 v-if="componentData">'))
        expect(panel).toBeLessThan(cv.indexOf('<div class="componentDetails" v-if="!isDocument">'))
        expect(cv).toContain('<n-gi v-if="!isDocument && myview === \'devops\'" span="10">')
        expect(cv).toContain('<n-gi v-else-if="!isDocument" span="10">')
        expect(cv).toContain('<div class="componentDetails" v-if="!isDocument">')
        // The right column hides on the wide tabs (Latest and, TEA-30, Submissions) and for a document.
        expect(cv).toContain('<n-gi v-if="!isDocument && !wideTab" span="7">')
        expect(cv).toContain("const wideTab = computed(() => selectedTab.value === 'latest' || selectedTab.value === 'submissions')")
        expect(cv).toMatch(/genApiKey\('rlz'\)/)
        expect(cv).toMatch(/isWritable && !isDocument" @click="genApiKey/)
        expect(cv).toMatch(/v-if="componentData && !isDocument" @click="navigateToVulnAnalysis"/)
        expect(cv).toMatch(/tab="Actions" v-if="[^"]*!isDocument"/)
        expect(cv).toMatch(/tab="Rules" v-if="[^"]*!isDocument"/)
        expect(cv).toMatch(/v-if="updatedComponent && componentData && !isDocument">\s*<label id="componentVersionSchemaLabel" for="componentVersionSchema">Version Schema/)
        expect(cv).toContain('value="Document" readonly')
    })

    // T-2605 (TPF-308): the component list and the perspective members dialog name DOCUMENT; the instance status
    // widget and the distribution classification stay views of software.
    it('the components cache and the perspective members ask for the listed kinds; the status and classification lists for software', () => {
        expect(src('../store.ts')).toContain('kinds: LISTED_COMPONENT_KINDS')
        expect(src('../store.ts')).toContain('kinds: $kinds')
        expect(src('../utils/graphqlQueries.ts')).toContain('componentsOfPerspective(perspectiveUuid: $perspectiveUuid, kinds: [GENERIC, HELM])')
        const org = src('OrgSettings.vue')
        expect(org).toContain('componentsOfPerspective(perspectiveUuid: $perspectiveUuid, kinds: $kinds)')
        expect(org).toContain('kinds: LISTED_COMPONENT_KINDS')
        expect(org).not.toContain('kinds: [GENERIC, HELM]')
        expect(src('DistributionOfOrg.vue')).toContain('kinds: [GENERIC, HELM]')
    })

    // T-2609 (TPF-308): a DOCUMENT component's kind is fixed at creation, so the page shows it read-only and does
    // not draw the Generic/Helm select.
    it('ComponentView shows a DOCUMENT kind read-only and draws the kind select for other kinds only', () => {
        const cv = src('ComponentView.vue')
        const tagOf = (marker: string): string => {
            const at = cv.indexOf(marker)
            expect(at, marker).toBeGreaterThan(-1)
            const open = cv.lastIndexOf('<div', at)
            return cv.slice(open, cv.indexOf('>', open) + 1)
        }
        const documentBlock = tagOf('data-testid="component-kind-document"')
        expect(documentBlock).toContain("componentData.kind === 'DOCUMENT'")
        const selectBlock = tagOf('id="componentKindLabel"')
        expect(selectBlock).toContain("componentData.kind !== 'DOCUMENT'")
        const after = cv.slice(cv.indexOf('data-testid="component-kind-document"'))
        expect(after.slice(0, after.indexOf('</div>'))).toContain('value="Document" readonly')
    })

    it('BranchView lists software dependencies and groups the documents, collapsed', () => {
        const bv = src('BranchView.vue')
        expect(bv).toContain(':data="dependencyGroups.software"')
        expect(bv).toContain('v-if="dependencyGroups.documents.length"')
        expect(bv).toContain('<n-collapse-item :title="`Documents (${dependencyGroups.documents.length})`"')
    })

    it('the PERT and timeline cards lead with the key', () => {
        expect(src('AiAgentTaskPertView.vue')).toContain("return refWithLevel(cardRef(t, 'draft'), t, props.board)")
        expect(src('AiAgentTaskTimelineView.vue')).toContain('return refWithLevel(cardRef(t, (t.title ?? \'\').slice(0, 12)), t, props.board)')
    })

    it('ReleaseView shows a document round as the round, without the software panels (RD2-24)', () => {
        const rv = src('ReleaseView.vue')
        expect(rv).toContain('const isDocumentRound = computed(() => !!release.value?.document)')
        expect(rv).toContain('<div class="container" v-if="isDocumentRound && documentRound" data-testid="document-round">')
        for (const field of ['label="Document"', 'label="Round"', 'label="File"', 'data-testid="round-task"',
            'data-testid="round-board"', 'label="Review items"', 'data-testid="round-element-checks"', 'label="Elements"']) {
            expect(rv, field).toContain(field)
        }
        // the four software panels: vulnerabilities, the SBOM changes and BOM components, deliverables, VEX
        expect(rv).toContain('<n-gi v-if="!isDocumentRound" span="7 s:2">')
        expect(rv).toContain("v-if=\"updatedRelease.componentDetails.type === 'COMPONENT' && !isHardware && !isDocumentRound\"")
        expect(rv).toContain('<n-tab-pane v-if="!isDocumentRound" name="bomComponents" tab="BOM Components">')
        expect(rv).toContain("<div class=\"container\" v-if=\"updatedRelease.componentDetails.type === 'COMPONENT' && !isDocumentRound\">")
        expect(rv).toContain('<n-tab-pane v-if="!isDocumentRound" name="vex" tab="VEX">')
        expect(rv).toContain("roundTask.value = await store.dispatch('fetchDocumentRoundTask', task)")
    })

    it('the round page spaces its links and verdict, hides an empty File row, and the store keeps each doc with its read (RD2-24 run 1)', () => {
        const rv = src('ReleaseView.vue')
        const round = rv.slice(rv.indexOf('data-testid="document-round"'), rv.indexOf('</n-descriptions>', rv.indexOf('data-testid="document-round"')))
        expect(round).not.toContain('class="ml-2"')
        expect(rv.match(/class="round-gap"/g)?.length).toBe(2)
        expect(rv).toContain('.round-gap { margin-left: 8px; }')
        expect(rv).toContain('<n-descriptions-item v-if="documentRound.path" label="File">')
        const store = src('../store.ts')
        const task = store.indexOf('async fetchDocumentRoundTask')
        const rounds = store.indexOf('async fetchDocumentRounds (')
        expect(store.slice(store.lastIndexOf('/**', task), task)).toContain('The task a document round belongs to')
        expect(store.slice(store.lastIndexOf('/**', rounds), rounds)).toContain("A document component's rounds")
    })

    it('a round\'s Components tab shows the round block and its Source Code Entries, nothing else (RD2-24 architecture-2 §2)', () => {
        const rv = src('ReleaseView.vue')
        const start = rv.indexOf('<n-tab-pane name="components" tab="Components">')
        const pane = rv.slice(start, rv.indexOf('</n-tab-pane>', start))
        const sections = [...pane.matchAll(/<div class="container"(?: v-if="([^"]*)")?[^>]*>\s*<h3>\s*([^<\n]*?)\s*(?:<|\n)/g)]
            .map(m => ({ guard: m[1] ?? '', heading: m[2] }))
        expect(sections.map(s => s.heading)).toEqual(['Document round', 'Components', 'Source Code Entries',
            'Source Code Entries from Failed/Pending Releases', 'Artifacts', 'Generated artifacts',
            'Produced Deliverables', 'Inbound Deliverables'])
        // The TEA section is a tab of its own now, hidden for a round as the section was.
        expect(rv).toContain("computed(() => teaView.value?.publishing === 'ENABLED' && !isDocumentRound.value)")
        // So are the Regulatory submissions, hidden for a round as their section was.
        expect(rv).toMatch(/const regulatoryTabShown: ComputedRef<boolean> = computed\(\(\) => submissionsAvailable\(myUser\?\.installationType\)\s*&& !isDocumentRound\.value/)
        // A round's component is never a PRODUCT, so a PRODUCT-only section does not render for one.
        const shownForARound = sections.filter(s => s.guard !== 'false' && !s.guard.includes('!isDocumentRound')
            && !/componentDetails\.type === 'PRODUCT'$/.test(s.guard))
        expect(shownForARound.map(s => s.heading)).toEqual(['Document round', 'Source Code Entries'])
        expect(sections.find(s => s.heading === 'Source Code Entries')?.guard).not.toContain('isDocumentRound')
    })
})
