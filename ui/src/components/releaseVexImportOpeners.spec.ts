// @vitest-environment happy-dom
//
// FDAW-175 T-11 (F-10): the two openers of the release VEX import dialog. VulnerabilityModal mounts with its child
// dialogs stubbed and shows the button only with canImportVex, a release and outside the artifact view; applied
// becomes refresh-data. ReleaseView and BranchView cannot be mounted in the unit suite, so their bindings are pinned
// on the source, as the other releaseView*Wiring specs do; the hosts that do not handle refresh-data pass nothing.
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { readFileSync } from 'fs'
import { resolve } from 'path'
import { withoutComments } from '@/utils/specText'
import { BomSubTab, bomSubTabFromQuery } from '@/utils/releaseTabs'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('vuex', () => ({ useStore: () => ({ getters: { myorg: { uuid: 'o1' }, myuser: {} }, dispatch: vi.fn() }) }))
vi.mock('vue-router', () => ({
    useRouter: () => ({ push: vi.fn(), resolve: () => ({ href: '/x' }) }),
    useRoute: () => ({ params: {}, query: {} }),
    RouterLink: { props: ['to'], template: '<a><slot/></a>' }
}))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => ({ error: vi.fn(), success: vi.fn() }) }))

const { default: VulnerabilityModal } = await import('./VulnerabilityModal.vue')

const ImportStub = { name: 'ImportReleaseVexModal', props: ['show', 'org', 'release'], emits: ['applied', 'update:show'],
    template: '<div data-testid="import-stub" :data-show="String(show)" :data-release="release" :data-org="org"></div>' }
const global = {
    stubs: {
        Modal: { props: ['show'], template: '<div v-if="show"><slot name="header"/><slot/></div>' },
        ImportReleaseVexModal: ImportStub,
        KevDetailsModal: true,
        VulnerabilityDetailsModal: true,
        CreateVulnAnalysisModal: true,
        ViewVulnAnalysisModal: true
    }
}

async function openModal (props: any) {
    const w = mount(VulnerabilityModal, { props: { show: true, data: [], orgUuid: 'o1', ...props }, global })
    await flushPromises()
    return w
}
const button = (w: any) => w.find('[data-testid="findings-import-vex"]')

describe('VulnerabilityModal Import VEX opener (T-11)', () => {
    it('shows the button with canImportVex and a release uuid, and opens the dialog with the org and the release', async () => {
        const w = await openModal({ canImportVex: true, releaseUuid: 'r1' })
        expect(button(w).exists()).toBe(true)
        expect(button(w).text()).toBe('Import VEX...')
        const stub = w.find('[data-testid="import-stub"]')
        expect(stub.attributes('data-show')).toBe('false')
        await button(w).trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="import-stub"]').attributes('data-show')).toBe('true')
        expect(w.find('[data-testid="import-stub"]').attributes('data-release')).toBe('r1')
        expect(w.find('[data-testid="import-stub"]').attributes('data-org')).toBe('o1')
        w.unmount()
    })

    it('emits refresh-data when the dialog applied', async () => {
        const w = await openModal({ canImportVex: true, releaseUuid: 'r1' })
        w.findComponent(ImportStub).vm.$emit('applied', { applied: 1 })
        await flushPromises()
        expect(w.emitted('refresh-data')).toHaveLength(1)
        w.unmount()
    })

    it('no button without canImportVex (the default)', async () => {
        const w = await openModal({ releaseUuid: 'r1' })
        expect(button(w).exists()).toBe(false)
        expect(w.find('[data-testid="import-stub"]').exists()).toBe(false)
        w.unmount()
    })

    it('no button with a blank release uuid (ReleaseView\'s artifact opener) or in the artifact view', async () => {
        const blank = await openModal({ canImportVex: true, releaseUuid: '' })
        expect(button(blank).exists()).toBe(false)
        blank.unmount()
        const artifact = await openModal({ canImportVex: true, releaseUuid: 'r1', artifactViewOnly: true })
        expect(button(artifact).exists()).toBe(false)
        artifact.unmount()
    })
})

// FDAW-212 T-1: the opener sits in an n-space beside Export; the button coming and going logs no duplicate-key warning.
describe('VulnerabilityModal Import VEX opener: no duplicate-key warnings (FDAW-212 T-1)', () => {
    it('the button shown, hidden and shown again', async () => {
        const warnings: string[] = []
        const config = { warnHandler: (msg: string) => { warnings.push(msg) } }
        const w = mount(VulnerabilityModal, { props: { show: true, data: [], orgUuid: 'o1', releaseUuid: 'r1' },
            global: { ...global, config } })
        await flushPromises()
        for (const canImportVex of [true, false, true]) {
            await w.setProps({ canImportVex })
            await flushPromises()
            expect(button(w).exists()).toBe(canImportVex)
        }
        await button(w).trigger('click')
        await flushPromises()
        expect(warnings.filter(m => m.includes('Duplicate keys'))).toEqual([])
        w.unmount()
    })
})

function source (file: string): string {
    return withoutComments(readFileSync(resolve(__dirname, file), 'utf8'))
}
const modalBinding = (code: string) => code.match(/<vulnerability-modal\b[\s\S]*?\/>/)?.[0] || ''

describe('the hosts (T-11)', () => {
    it('ReleaseView: the VEX sub-tab button opens the dialog with the release, for a writer of finding analyses', () => {
        const code = source('./ReleaseView.vue')
        const tab = code.match(/<n-tab-pane name="vexSub"[\s\S]*?<\/n-tab-pane>/)?.[0] || ''
        expect(tab).toMatch(/<div v-if="canImportReleaseVex">\s*<n-button[^>]*data-testid="release-import-vex"[\s\S]*?@click="showImportReleaseVexModal = true">Import VEX\.\.\.<\/n-button>/)
        expect(code).toMatch(/const canImportReleaseVex: ComputedRef<boolean> = computed\(\(\): boolean => canWriteFindingAnalysisHere\.value && isWritable\.value\)/)
        const dialog = code.match(/<import-release-vex-modal[\s\S]*?\/>/)?.[0] || ''
        expect(dialog).toContain('v-model:show="showImportReleaseVexModal"')
        expect(dialog).toContain(':release="releaseUuid"')
        expect(dialog).toContain('@applied="onReleaseVexImported"')
        expect(code).toMatch(/async function onReleaseVexImported \(\) \{\s*await fetchReleaseVexProposals\(\)\s*await fetchRelease\(\)\s*\}/)
        expect(code).toMatch(/^import ImportReleaseVexModal from '\.\/ImportReleaseVexModal\.vue'/m)
    })

    it('ReleaseView: the findings list gets can-import-vex, false for the artifact opener, and handles refresh-data', () => {
        const binding = modalBinding(source('./ReleaseView.vue'))
        expect(binding).toContain(':can-import-vex="canWriteFindingAnalysisHere && isWritable && !currentArtifactDisplayId"')
        expect(binding).toContain(':release-uuid="currentArtifactDisplayId ? \'\' : releaseUuid"')
        expect(binding).toContain('@refresh-data="handleRefreshVulnerabilityData"')
    })

    it('ReleaseView: ?tab=vex opens BOM Components on the VEX sub-tab (SAFE-74)', () => {
        const code = source('./ReleaseView.vue')
        expect(code).toMatch(/async function openLinkedSubTab \(\) \{\s*const linkedSubTab = bomSubTabFromQuery\(route, props\.uuidprop\)\s*if \(!linkedSubTab \|\| isDocumentRound\.value\) return\s*bomSubTab\.value = linkedSubTab\s*activeTab\.value = BOM_COMPONENTS_TAB\s*await handleTabSwitch\(BOM_COMPONENTS_TAB\)\s*\}/)
        expect(code).toMatch(/await fetchRelease\(\)[\s\S]*?await openLinkedSubTab\(\)\s*\}\)/)
        expect(code).not.toContain("activeTab.value = 'vex'")
        expect(bomSubTabFromQuery({ name: 'ReleaseView', query: { tab: 'vex' } })).toBe(BomSubTab.VEX)
    })

    it('BranchView passes it from canWriteFindingAnalysis and handles refresh-data', () => {
        const code = source('./BranchView.vue')
        const binding = modalBinding(code)
        expect(binding).toContain(':can-import-vex="canImportVexHere"')
        expect(binding).toContain('@refresh-data="handleRefreshVulnerabilityData"')
        expect(code).toMatch(/const canImportVexHere: ComputedRef<boolean> = computed\(\(\): boolean =>\s*canWriteFindingAnalysis\(Object\.values\(myUser\?\.permissions\?\.permissions \|\| \{\}\), currentReleaseOrgUuid\.value\) && isWritable\.value\)/)
        expect(code).toMatch(/^import \{ canWriteFindingAnalysis \} from '@\/utils\/assessmentFields'/m)
    })

    it.each(['./MostRecentReleasesWidget.vue', './MarketingReleaseView.vue', './LatestReleasesOfComponent.vue',
        './AppHome.vue', './FindingsOverTimeChart.vue'])('%s passes no can-import-vex', (file) => {
        const code = source(file)
        expect(code).toContain('<vulnerability-modal')
        expect(code).not.toContain('can-import-vex')
        expect(code).not.toContain('canImportVex')
    })
})
