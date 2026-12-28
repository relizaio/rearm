import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Where the release page uses sbomReconcileStatus.ts. ReleaseView is never mounted in tests, so this reads its source
 * (comments stripped, white space folded); what the functions answer is tested in the two util specs.
 */
const { scriptSetup, script: plainScript, template } = parseSfc(readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')).descriptor
const script = (scriptSetup || plainScript)!.content.replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|[^:])\/\/.*$/gm, '$1')
const fold = (s: string) => s.replace(/\s+/g, ' ')
const fn = (name: string) => fold(script.match(new RegExp(`(async )?function ${name} ?\\([^)]*\\)[^{]*\\{[\\s\\S]*?\\n\\}`))?.[0] ?? '')

describe('the release page and an SBOM that was not processed', () => {
    it('draws the tag from sbomReconcileTag', () => {
        expect(fold(template!.content)).toMatch(/<n-tag v-if="sbomTag" data-testid="release-sbom-reconcile" :type="sbomTag\.type" [^>]*:title="sbomTag\.title" >\{\{ sbomTag\.label \}\}<\/n-tag>/)
        // the sentence on Reconcile needs what the button needs
        expect(fold(script)).toContain('sbomReconcileTag(updatedRelease.value, artifacts.value, isWritable.value && !holdsDocuments(updatedRelease.value?.componentDetails), sbomTagNowMs.value)')
        expect(template!.content).toContain('v-if="isWritable && !holdsDocuments(updatedRelease.componentDetails)"')
    })

    it('reads the state with the release, and after a lifecycle change', () => {
        expect(fn('fetchRelease')).toContain("withSbomReconcileStatus(graphqlClient, await store.dispatch('fetchReleaseById', rlzFetchObj), props.orgprop)")
        expect(fn('lifecycleChange')).toContain('await withSbomReconcileStatus(graphqlClient, await withIncompleteScanReasons(')
    })

    it('says so when Reconcile answers false, after the release was read again', () => {
        const text = fn('reconcileReleaseSbom')
        expect(text).toMatch(/reconcileReleaseSbomComponents === false\) \{ await fetchRelease\(\) notify\('warning', 'Not processed', reconcileLeftOutText\(release\.value\), 0\) \} else \{ notify\('success', 'Reconciled'/)
    })

    it('marks the rows of the own artifact table only, and draws the pill in place of the scan pill', () => {
        const own = script.slice(script.indexOf('const artifacts: ComputedRef<any> = computed('), script.indexOf('const underlyingReleaseArtifacts'))
        expect(own).toContain('ad.notProcessedPill = notProcessedPillOf(updatedRelease.value, ad)')
        expect(script.split('notProcessedPillOf(')).toHaveLength(2)
        expect(fn('renderDtrackPill')).toContain('row.notProcessedPill ?? dtrackPillOf(')
        expect(fn('renderArtifactFactsColumn')).toContain('row.metrics.notScannable && !row.notProcessedPill')
    })

    it('looks again when the next try is due, and stops with the page', () => {
        expect(fold(script)).toContain('watch(release, updateStatusPolling, { deep: true })')
        expect(fn('updateStatusPolling')).toContain('setTimeout(updateStatusPolling, Math.min(wait, 3_600_000))')
        expect(fold(script)).toMatch(/onUnmounted\(\(\) => \{[^}]*stopWaitingForSbomTry\(\)/)
    })

    it('loads the component list again once the reconcile is done', () => {
        expect(fold(script)).toContain('if (uuid === uuidBefore && wasPending && !pending && (sbomComponentsLoaded.value || sbomGraphLoaded.value)) void reloadSbomInventory()')
    })
})
