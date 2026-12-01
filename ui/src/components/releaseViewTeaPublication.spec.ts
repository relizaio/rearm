import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * TEA-5 (design 4.10 test 58): the release page's TEA actions, banner, TEA tab and History branch,
 * read from the SFC source with comments stripped (the narrow style of
 * releaseViewGeneratedArtifacts.spec.ts). The behaviour lives in utils/teaPublication.spec.ts;
 * this pins the wiring: the import, the header controls, the TEA tab and where the banner sits, the
 * History branch, and the gated query that loads the view.
 */
const read = (rel: string) => readFileSync(fileURLToPath(new URL(rel, import.meta.url)), 'utf8')
const strip = (source: string) => source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/<!--[\s\S]*?-->/g, '')
    .split('\n')
    .map(line => line.replace(/(^|[^:])\/\/.*$/, '$1'))
    .join('\n')

const source = read('./ReleaseView.vue')
const code = strip(source)
const template = code.slice(0, code.indexOf('<script'))

describe('ReleaseView TEA publication', () => {
    it('imports the helpers', () => {
        const helpers = ['teaPublishConfirm', 'teaHideConfirm', 'teaPublicUrlText', 'teaPublishSummary', 'teaCollectionRows',
            'teaEntryRows', 'teaPublicationBanner', 'teaPublicationHistoryText', 'teaConcealedText', 'teaPublishedWithText',
            'teaActErrorText']
        const imp = source.match(/import\s+\{([^}]*)\}\s+from\s+'@\/utils\/teaPublication'/)
        expect(imp).not.toBeNull()
        for (const h of helpers) expect(imp![1], h).toMatch(new RegExp('\\b' + h + '\\b'))
    })

    it('holds tea-publish, tea-republish, tea-hide and tea-badge in the header icon row, after the Export icon', () => {
        const exportIcon = template.indexOf('title="Export Release xBOM"')
        const headerEnd = template.indexOf('</n-gi>', exportIcon)
        expect(exportIcon).toBeGreaterThan(0)
        const header = template.slice(exportIcon, headerEnd)
        for (const id of ['tea-publish', 'tea-republish', 'tea-hide', 'tea-badge']) {
            expect(header, id).toContain(`data-testid="${id}"`)
        }
        expect(header).toContain('<template v-if="teaView && !isDocumentRound && !teaActing">')
        expect(header).toMatch(/:title="teaView\.canPublish \? 'Publish on TEA' : \(teaView\.refusalMessage/)
    })

    it('renders the section in its own TEA tab, gated on publishing ENABLED, and no longer in Components', () => {
        const line = '<n-tab-pane v-if="teaTabShown" name="tea" tab="TEA" data-testid="release-tea-tab">'
        const pane = template.indexOf(line)
        expect(pane).toBeGreaterThan(0)
        const body = template.slice(pane, template.indexOf('</n-tab-pane>', pane))
        expect(body).toContain('<div class="container" v-if="teaView.publication" data-testid="tea-section">')
        expect(body.slice(body.indexOf('data-testid="tea-section"'))).toMatch(/^[^\n]*\n\s*<h3>Transparency Exchange \(TEA\)<\/h3>/)
        expect(code).toMatch(/const teaTabShown: ComputedRef<boolean> = computed\(\(\) => teaView\.value\?\.publishing === 'ENABLED' && !isDocumentRound\.value\)/)
        const components = template.slice(template.indexOf('<n-tab-pane name="components" tab="Components">'),
            template.indexOf('name="underlyingArtifacts"'))
        expect(components.length).toBeGreaterThan(0)
        expect(components).not.toContain('tea-section')
        expect(components).not.toContain('Transparency Exchange')
        // The view selects the switch the tab reads.
        const queries = strip(read('../utils/graphqlQueries.ts'))
        const doc = (name: string) => {
            const at = queries.indexOf('query ' + name + '(')
            expect(at, name).toBeGreaterThan(0)
            return queries.slice(at, queries.indexOf('}`', at)).split('\n').map(l => l.trim())
        }
        expect(doc('ReleaseTeaPublicationView')).toContain('publishing')
        expect(queries).not.toContain('query ReleaseTeaPublicationViewCore(')
    })

    it('says the release is not published, with the refusal or the publish hint, when there is no publication', () => {
        const pane = template.slice(template.indexOf('name="tea" tab="TEA"'))
        const body = pane.slice(0, pane.indexOf('</n-tab-pane>'))
        const empty = body.slice(body.indexOf('<div class="container" v-else data-testid="tea-not-published">'))
        expect(body.indexOf('data-testid="tea-not-published"')).toBeGreaterThan(body.indexOf('data-testid="tea-section"'))
        expect(empty).toContain('<p>This release is not published on TEA.</p>')
        expect(empty).toContain('<p v-if="!teaView.canPublish && teaView.refusalMessage" data-testid="tea-not-published-reason" class="text-muted">{{ teaView.refusalMessage }}</p>')
        expect(empty).toMatch(/<p v-else-if="teaView\.canPublish" data-testid="tea-not-published-hint"[^>]*>[^<]*publish button[^<]*<\/p>/)
    })

    it('a hidden publication says so in a line of its own', () => {
        const section = template.slice(template.indexOf('data-testid="tea-section"'))
        expect(section.slice(0, section.indexOf('<n-data-table'))).toContain(
            '<div v-if="teaView.publication.state === \'HIDDEN\'" data-testid="tea-hidden"><strong>Hidden from TEA:</strong>')
    })

    it('marks the withdrawn revisions (FDAW-80): notice, unknown line, entry mark, and a read only for a publication', () => {
        const imp = source.match(/import\s+\{([^}]*)\}\s+from\s+'@\/utils\/teaWithdrawn'/)
        expect(imp).not.toBeNull()
        for (const h of ['loadTeaWithdrawn', 'teaMarkWithdrawn', 'teaWithdrawnNotice', 'TEA_WITHDRAWN_UNKNOWN']) {
            expect(imp![1], h).toMatch(new RegExp('\\b' + h + '\\b'))
        }
        const notice = '<n-alert v-if="teaWithdrawnLine" type="warning" :show-icon="false" style="margin-bottom: 8px;" data-testid="tea-withdrawn-notice">{{ teaWithdrawnLine }}</n-alert>'
        const unknown = '<div v-else-if="teaWithdrawn.failed" class="text-muted" style="margin-bottom: 8px;" data-testid="tea-withdrawn-unknown">{{ TEA_WITHDRAWN_UNKNOWN }}</div>'
        const table = '<n-data-table :data="teaCollections" :columns="teaCollectionsTableFields" :row-key="teaRowKey" />'
        const section = template.slice(template.indexOf('data-testid="tea-section"'))
        const at = [notice, unknown, table].map(t => section.indexOf(t))
        expect(at[0]).toBeGreaterThan(0)
        expect(at[1]).toBeGreaterThan(at[0])
        expect(at[2]).toBeGreaterThan(at[1])
        expect(code).toContain('teaWithdrawnNotice(teaView.value?.collections, teaWithdrawn.value.withdrawn)')
        expect(code).toContain('data: teaMarkWithdrawn(teaEntryRows(row.collection, teaView.value?.apiBase), teaWithdrawn.value.withdrawn),')
        expect(code).toContain("h('strong', { 'data-testid': 'tea-entry-withdrawn' }, row.withdrawn)")
        const load = code.slice(code.indexOf('async function loadTeaPublication'))
        const body = load.slice(0, load.indexOf('\n}\n'))
        const set = body.indexOf('teaView.value = resp.data?.releaseTeaPublicationView ?? null')
        const gate = body.indexOf('if (teaView.value?.publication) {')
        const read = body.indexOf('const state = await loadTeaWithdrawn(graphqlClient, forRelease)')
        const keep = body.indexOf('if (seq === teaViewLoadSeq) teaWithdrawn.value = state')
        expect(set).toBeGreaterThan(0)
        expect(gate).toBeGreaterThan(set)
        expect(read).toBeGreaterThan(gate)
        expect(keep).toBeGreaterThan(read)
        expect(code.split('teaWithdrawn.value = { withdrawn: null, failed: false }').length - 1).toBe(2)
    })

    it('the badge opens the TEA tab, and an open TEA tab that goes away falls back to Components', () => {
        const badge = template.slice(template.indexOf('data-testid="tea-badge"'))
        expect(badge.slice(0, badge.indexOf('</span>'))).toContain('@click="openTeaTab"')
        expect(code).not.toContain('scrollToTeaSection')
        const open = code.slice(code.indexOf('function openTeaTab'))
        expect(open.slice(0, open.indexOf('\n}\n'))).toContain("if (teaTabShown.value) activeTab.value = 'tea'")
        expect(code).toMatch(/watch\(teaTabShown, \(shown\) => \{\s*if \(!shown && activeTab\.value === 'tea'\) activeTab\.value = 'components'\s*\}\)/)
    })

    it('re-publishes with the WorldUpload icon, titled for a new version only on change', () => {
        const at = template.indexOf('data-testid="tea-republish"')
        const icon = template.slice(template.lastIndexOf('<Icon', at), template.indexOf('</Icon>', at))
        expect(icon).toContain('title="Re-publish on TEA (a new version only if anything changed)"')
        expect(icon).toContain('<WorldUpload/>')
        expect(icon).not.toContain('<Refresh/>')
        expect(source).toMatch(/import \{[^}]*\bWorldUpload\b[^}]*\} from '@vicons\/tabler'/)
    })

    it('puts tea-public-banner under the title block, before the tabs', () => {
        const title = template.indexOf('<div v-if="release && release.componentDetails">')
        const grid = template.indexOf('</n-grid>', title)
        const banner = template.indexOf('data-testid="tea-public-banner"')
        expect(banner).toBeGreaterThan(grid)
        expect(banner).toBeLessThan(template.indexOf('<n-tabs'))
        expect(template).toMatch(/<n-alert v-if="teaBanner" data-testid="tea-public-banner" type="error" :closable="false"/)
    })

    it('the section names why it is concealed and, for a cascade child, the product in place of the profile (round 2, 80)', () => {
        const section = template.slice(template.indexOf('data-testid="tea-section"'))
        const body = section.slice(0, section.indexOf('<n-data-table'))
        expect(body).toContain('<div v-if="teaConcealedLine" data-testid="tea-concealed">{{ teaConcealedLine }}</div>')
        expect(body).toMatch(/<div v-if="teaView\.publication\.cascadeOf" data-testid="tea-published-with">\{\{ teaPublishedWithText\(teaView\.publication\) \}\}<\/div>\s*<div v-else><strong>Profile: <\/strong>/)
        expect(code).toMatch(/const teaConcealedLine[^=]*= computed\(\(\) => teaConcealedText\(teaView\.value\?\.publication,\s*updatedRelease\.value\?\.lifecycle\)\)/)
        const queries = strip(read('../utils/graphqlQueries.ts'))
        const fields = queries.slice(queries.indexOf('const TEA_PUBLICATION_FIELDS_GQL'))
        const block = fields.slice(0, fields.indexOf('`', fields.indexOf('`') + 1))
        expect(block).toContain('concealedBecause')
        expect(block).toContain('cascadeOfLabel')
    })

    it('the publish and hide acts go through withTeaProgress, whose catch says what teaActErrorText says, then reloads the section (round 4, 95)', () => {
        for (const fn of ['async function runTeaPublish', 'async function hideOnTea']) {
            const start = code.indexOf(fn)
            expect(start, fn).toBeGreaterThan(0)
            const body = code.slice(start, code.indexOf('\n}\n', start))
            expect(body, fn).toContain('await withTeaProgress(')
            expect(body, fn).not.toContain('parseGraphQLError')
        }
        const start = code.indexOf('async function withTeaProgress')
        const body = code.slice(start, code.indexOf('\n}\n', start))
        expect(body).toMatch(/catch \(err: any\) \{\s*await Swal\.fire\(\{ titleText: 'Error!', text: teaActErrorText\(err\), icon: 'error' \}\)\s*\} finally \{\s*teaActing\.value = null\s*\}\s*await refreshAfterTeaAct\(\)/)
    })

    it('after a TEA act the whole release is refetched (generated artifacts and identifiers too), the publication as the fallback', () => {
        const start = code.indexOf('async function refreshAfterTeaAct')
        expect(start).toBeGreaterThan(0)
        const body = code.slice(start, code.indexOf('\n}\n', start))
        expect(body).toMatch(/try \{\s*await fetchRelease\(\)\s*\} catch \(e\) \{[\s\S]*await loadTeaPublication\(\)\s*\}/)
        const fetch = code.slice(code.indexOf('async function fetchRelease ()'))
        const fetchBody = fetch.slice(0, fetch.indexOf('\n}\n'))
        expect(fetchBody).toContain('loadSyntheticArtifacts()')
        expect(fetchBody).toContain('loadTeaPublication()')
    })

    it('has a TEA_PUBLICATION branch in the History renderer', () => {
        expect(code).toMatch(/row\.rus === 'TEA_PUBLICATION'[\s\S]{0,80}teaPublicationHistoryText\(row, teaView\.value\)/)
    })
})

describe('the TEA view rides its own gated query, never the shared release fragments', () => {
    const queries = strip(read('../utils/graphqlQueries.ts'))

    it.each(['singleReleaseDataNoParent', 'singleReleaseProductNoParent'])('%s does not select teaPublication', (fragment) => {
        const start = queries.indexOf(`const ${fragment} =`)
        expect(start).toBeGreaterThanOrEqual(0)
        const end = queries.indexOf('`', queries.indexOf('`', start) + 1)
        expect(queries.slice(start, end)).not.toContain('teaPublication')
    })

    it('loadTeaPublication is gated by teaProfilesAvailable before it sends the query', () => {
        const load = code.slice(code.indexOf('async function loadTeaPublication'))
        const gate = load.indexOf('if (!teaProfilesAvailable(myUser?.installationType)) return')
        const query = load.indexOf('graphqlQueries.ReleaseTeaPublicationViewGql')
        expect(gate).toBeGreaterThan(0)
        expect(query).toBeGreaterThan(gate)
        expect(load.slice(0, load.indexOf('\n}\n'))).toContain('if (seq !== teaViewLoadSeq) return')
    })

    it('queries the full view directly: every edition serves TeaPublishPreview.publishing, so no CORE fallback', () => {
        const load = code.slice(code.indexOf('async function loadTeaPublication'))
        const body = load.slice(0, load.indexOf('\n}\n'))
        expect(body).toContain('query: graphqlQueries.ReleaseTeaPublicationViewGql')
        expect(body).not.toContain('loadWithSchemaDriftFallback')
        expect(body).not.toContain('ReleaseTeaPublicationViewCoreGql')
    })

    it('starts the load from fetchRelease and reloads after each mutation', () => {
        const fetch = code.slice(code.indexOf('async function fetchRelease ()'))
        expect(fetch.slice(0, fetch.indexOf('\n}\n'))).toContain('loadTeaPublication()')
        for (const fn of ['async function runTeaPublish', 'async function hideOnTea']) {
            const body = code.slice(code.indexOf(fn))
            expect(body.slice(0, body.indexOf('\n}\n')), fn).toContain('await withTeaProgress(')
        }
        {
            const body = code.slice(code.indexOf('async function withTeaProgress'))
            expect(body.slice(0, body.indexOf('\n}\n'))).toContain('await refreshAfterTeaAct()')
        }
    })

    it('graphqlQueries carries the four TEA publication documents', () => {
        for (const doc of ['ReleaseTeaPublicationViewGql', 'PublishReleaseOnTeaGql', 'RepublishReleaseOnTeaGql', 'HideReleaseOnTeaGql']) {
            expect(queries).toMatch(new RegExp('\\b' + doc + ': '))
        }
        expect(queries).toContain('releaseTeaPublicationView(release: $release)')
        expect(queries).toContain('publishReleaseOnTea(release: $release, comment: $comment)')
        expect(queries).toContain('republishReleaseOnTea(release: $release, comment: $comment)')
        expect(queries).toContain('hideReleaseOnTea(release: $release, comment: $comment)')
    })
})

// TPF-257 (design 3.9, row T-891): the publish of releases without an SBOM. The guard against the
// defect "the UI sends the argument without asking": the policy comes only from teaPublishVariables,
// with the list the confirmed dialog was built from, and only after the isConfirmed return.
describe('ReleaseView asks before a TEA publish of releases without an SBOM (T-891)', () => {
    const fnBody = (name: string) => {
        const start = code.indexOf(name)
        expect(start, name).toBeGreaterThan(0)
        return code.slice(start, code.indexOf('\n}\n', start))
    }

    it('imports the gate, the variables, the state line and the row type', () => {
        const imp = source.match(/import\s+\{([^}]*)\}\s+from\s+'@\/utils\/teaPublication'/)
        for (const h of ['teaNoSbomConfirmAvailable', 'teaPublishVariables', 'teaNoAggregateText', 'TeaReleaseWithoutSbom']) {
            expect(imp![1], h).toMatch(new RegExp('\\b' + h + '\\b'))
        }
    })

    it('the literal PUBLISH_WITHOUT_AGGREGATE does not occur in the component', () => {
        expect(source).not.toContain('PUBLISH_WITHOUT_AGGREGATE')
        expect(source).not.toMatch(/noSbom\s*:/)
    })

    // FDAW-193 (merge of main): the dialog and the act moved into runTeaPublishFlow (FDAW-39), so the
    // order of dialog, isConfirmed return and mutate is checked there; the gate, the read and the one
    // list the dialog and the variables are built from stay in runTeaPublish.
    it('reads the list on the click behind the gate, builds the dialog from it, and sends after the isConfirmed return', () => {
        const body = fnBody('async function runTeaPublish (mutation: any, noSbomMutation: any, field: string, share: TeaShare | null = null)')
        const gate = body.indexOf('const askNoSbom = noSbomMutation != null && teaNoSbomConfirmAvailable(myUser?.installationType)')
        const listRead = body.indexOf('await loadTeaReleasesWithoutSbom(view.release)')
        const failed = body.indexOf('if (listed === null) return')
        const flow = body.indexOf('await runTeaPublishFlow(')
        for (const [what, at] of Object.entries({ gate, listRead, failed, flow })) expect(at, what).toBeGreaterThan(0)
        expect(listRead).toBeGreaterThan(gate)
        expect(body.slice(gate, listRead)).toContain('if (askNoSbom) {')
        expect(failed).toBeGreaterThan(listRead)
        expect(flow).toBeGreaterThan(failed)
        // The dialog and the variables use the same list, which is assigned only before the flow starts.
        expect(body.slice(flow)).toContain('mutation: askNoSbom ? noSbomMutation : mutation,')
        expect(body.slice(flow)).toContain('variables: askNoSbom ? teaPublishVariables(view.release, withoutSbom) : { release: view.release },')
        expect(body.slice(flow)).toMatch(/\bwithoutSbom,/)
        const assignments = [...body.matchAll(/\bwithoutSbom\s*=[^=]/g)].map(m => m.index!)
        expect(assignments.length).toBeGreaterThan(0)
        for (const at of assignments) expect(at).toBeLessThan(flow)
        expect(body).not.toMatch(/withoutSbom\.(push|splice|unshift)/)
        // In the flow: the publish dialog is built from that list, and the variables go out only after the
        // isConfirmed return (the share keeps its own variables).
        const flowCode = strip(read('../utils/teaPublishFlow.ts'))
        const start = flowCode.indexOf('export async function runTeaPublishFlow')
        const fbody = flowCode.slice(flowCode.indexOf('if (!view) return', start), flowCode.indexOf('\n}\n', start))
        const dialog = fbody.indexOf('teaPublishConfirm(view, names, partial, withoutSbom)')
        const confirmed = fbody.indexOf('} else if (answer?.isConfirmed !== true) {')
        const mutate = fbody.indexOf('client.mutate(')
        for (const [what, at] of Object.entries({ dialog, confirmed, mutate })) expect(at, what).toBeGreaterThan(0)
        expect(confirmed).toBeGreaterThan(dialog)
        expect(mutate).toBeGreaterThan(confirmed)
        expect(fbody.slice(mutate)).toContain(': (variables ?? { release: view.release }),')
        expect(fbody).not.toMatch(/\b(withoutSbom|variables)\s*=[^=>]/)
    })

    it('the read is no-cache, shows a failure as the act error and sends nothing, and never runs on page load', () => {
        const body = fnBody('async function loadTeaReleasesWithoutSbom')
        expect(body).toContain('query: graphqlQueries.ReleaseTeaPublicationNoSbomGql')
        expect(body).toContain("fetchPolicy: 'no-cache'")
        expect(body).toMatch(/catch \(err: any\) \{\s*await Swal\.fire\(\{ titleText: 'Error!', text: teaActErrorText\(err\), icon: 'error' \}\)\s*return null\s*\}/)
        expect(fnBody('async function loadTeaPublication')).not.toContain('NoSbom')
        expect(code.split('ReleaseTeaPublicationNoSbomGql').length - 1).toBe(1)
    })

    it('publish and re-publish hand their no-SBOM documents to runTeaPublish', () => {
        expect(code).toMatch(/const publishOnTea = \(\) => runTeaPublish\(graphqlQueries\.PublishReleaseOnTeaGql,\s*graphqlQueries\.PublishReleaseOnTeaNoSbomGql, 'publishReleaseOnTea'\)/)
        expect(code).toMatch(/const republishOnTea = \(\) => runTeaPublish\(graphqlQueries\.RepublishReleaseOnTeaGql,\s*graphqlQueries\.RepublishReleaseOnTeaNoSbomGql, 'republishReleaseOnTea'\)/)
    })

    it('the TEA section shows the no-aggregate state line beside the concealed line (T-894)', () => {
        const section = template.slice(template.indexOf('data-testid="tea-section"'))
        const body = section.slice(0, section.indexOf('<n-data-table'))
        expect(body).toMatch(/<div v-if="teaConcealedLine" data-testid="tea-concealed">\{\{ teaConcealedLine \}\}<\/div>\s*<div v-if="teaNoAggregateLine" data-testid="tea-no-aggregate">\{\{ teaNoAggregateLine \}\}<\/div>/)
        expect(code).toMatch(/const teaNoAggregateLine[^=]*= computed\(\(\) => teaNoAggregateText\(teaView\.value\)\)/)
    })
})

describe('ReleaseView waits for a TEA act with a spinner', () => {
    const rv = read('./ReleaseView.vue')
    it('runs publish, re-publish and hide through withTeaProgress, one at a time', () => {
        expect(rv).toContain("await withTeaProgress(act, view, async () => {")
        expect(rv).toContain("await withTeaProgress('hide', view, async () => {")
        expect(rv).toContain('if (teaActing.value) return')
        expect(rv).toContain('Swal.fire({ ...teaActProgress(act, view), didOpen: () => Swal.showLoading() })')
    })
    it('shows the header spinner instead of the TEA buttons while an act runs', () => {
        expect(rv).toContain('<span v-if="teaActing" data-testid="tea-acting"')
        expect(rv).toContain('<template v-if="teaView && !isDocumentRound && !teaActing">')
    })
})

describe('ReleaseView reads the narrative default of the release\'s own organization', () => {
    const rv = read('./ReleaseView.vue')
    it('uses the selected org only when it is the release\'s org, else reads that org', () => {
        expect(rv).toContain('if (org && org === store.getters.myorg?.uuid) return store.getters.myorg?.settings?.fdaAssessmentNarrative')
        expect(rv).toContain("return releaseOrgNarrative.value.org === org ? releaseOrgNarrative.value.text : ''")
        expect(rv).toContain('organizations { uuid settings { fdaAssessmentNarrative } }')
        expect(rv).toContain('    loadReleaseOrgNarrative()')
    })
})

// FDAW-39 row 51 (e): the share wiring, runTeaPublish through runTeaPublishFlow, withTeaProgress as at the
// base, the labeling-text note and the partial list's CSS rule.
describe('ReleaseView, OrgSettings and App: Share with customers and the partial list (FDAW-39 row 51 (e))', () => {
    const rv = read('./ReleaseView.vue')
    const rvCode = strip(rv)
    const bodyOf = (fn: string) => {
        const start = rvCode.indexOf(fn)
        expect(start, fn).toBeGreaterThan(0)
        return rvCode.slice(start, rvCode.indexOf('\n}\n', start))
    }

    it('passes the view, the acting flag and the share event to ReleaseSubmissionsPanel', () => {
        const start = rv.indexOf('<ReleaseSubmissionsPanel')
        const tag = rv.slice(start, rv.indexOf('/>', start))
        expect(tag).toContain(':tea-view="teaView"')
        expect(tag).toContain(':tea-acting="teaActing !== null"')
        expect(tag).toContain('@share="shareWithCustomers"')
    })

    it('shareWithCustomers names both mutation documents and chooses on the publication', () => {
        const body = bodyOf('function shareWithCustomers')
        expect(body).toContain('graphqlQueries.PublishReleaseOnTeaGql')
        expect(body).toContain('graphqlQueries.RepublishReleaseOnTeaGql')
        expect(body).toContain('teaView.value?.publication')
    })

    it('runTeaPublish runs the flow with the admin flag, withTeaProgress and the loading mark; withTeaProgress keeps three parameters', () => {
        const body = bodyOf('async function runTeaPublish')
        expect(body).toContain('runTeaPublishFlow(')
        expect(body).toContain('isOrgAdmin.value')
        expect(body).toContain('await withTeaProgress(act, view, async () => {')
        expect(body).toContain('Swal.showLoading()')
        expect(rv).toContain('async function withTeaProgress (act: TeaAct, view: any, run: () => Promise<void>)')
    })

    it('OrgSettings has the TEA note after the third labeling text, bound to FDA_PROSE_TEA_NOTE, which equals its literal', async () => {
        const os = read('./OrgSettings.vue')
        const block = os.indexOf('data-testid="org-submission-texts-block"')
        const input = os.indexOf('v-model:value="orgSettings.fdaRiskIncreasesNotice"')
        const note = os.indexOf('data-testid="fda-prose-tea-note"')
        expect(block).toBeGreaterThan(0)
        expect(input).toBeGreaterThan(block)
        expect(note).toBeGreaterThan(input)
        expect(note).toBeLessThan(os.indexOf('data-testid="org-submission-texts-save"', block))
        expect(os.slice(note, os.indexOf('\n', note))).toContain('{{ FDA_PROSE_TEA_NOTE }}')
        const { FDA_PROSE_TEA_NOTE } = await import('@/utils/fdaProseInput')
        expect(FDA_PROSE_TEA_NOTE).toBe('These three labeling texts are published in the device support statement on TEA, to '
            + 'public readers when the TEA settings are public. Write a reference as a document number, or as a link that needs '
            + "the reader's own sign-in.")
    })

    it('App.vue keeps the partial list one line per child', () => {
        const app = read('../App.vue')
        expect(app).toMatch(/\.tea-partial-children \{[^}]*white-space: pre-line;/)
    })
})
