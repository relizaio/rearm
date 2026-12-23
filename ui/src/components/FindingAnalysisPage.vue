<template>
    <div class="finding-analysis-page">
        <n-tabs ref="findingTabsRef" v-model:value="activeTab" type="line" show-scroll-button animated @update:value="onTabChange" v-tabs-a11y>
            <n-tab-pane name="findings" tab="Finding Analysis">
                <vulnerability-analysis />
            </n-tab-pane>
            <n-tab-pane name="vex" tab="VEX Statement Proposals">
                <vex-proposals-inbox />
            </n-tab-pane>
            <n-tab-pane name="attestations" tab="Mitigation Attestations">
                <mitigation-attestations-inbox />
            </n-tab-pane>
            <n-tab-pane name="safety" tab="Safety Context">
                <n-card title="Safety Context Proposals">
                    <safety-context-proposals />
                </n-card>
            </n-tab-pane>
        </n-tabs>
    </div>
</template>

<script lang="ts">
export default {
    name: 'FindingAnalysisPage'
}
</script>

<script lang="ts" setup>
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { NCard, NTabs, NTabPane } from 'naive-ui'
import { useTabsActiveInView } from '@/utils/useTabsActiveInView'
import type { TabsScrollInst } from '@/utils/useTabsActiveInView'
import { vTabsA11y } from '@/utils/tabsA11y'
import VulnerabilityAnalysis from './VulnerabilityAnalysis.vue'
import VexProposalsInbox from './VexProposalsInbox.vue'
import MitigationAttestationsInbox from './MitigationAttestationsInbox.vue'
import SafetyContextProposals from './SafetyContextProposals.vue'

type TabKey = 'findings' | 'vex' | 'attestations' | 'safety'

const route = useRoute()
const router = useRouter()
const activeTab = ref<TabKey>('findings')

function parseTab(q: unknown): TabKey {
    if (q === 'vex' || q === 'attestations' || q === 'findings' || q === 'safety') return q
    return 'findings'
}

// The URL is the single source of tab truth: onTabChange only writes the
// query, and this watcher applies it to local state. Immediate so the
// deep-linked tab is honored on mount; reactive because query-only
// navigations no longer remount the view (router-view keys on path).
watch(() => route.query.tab, (q) => {
    activeTab.value = parseTab(q)
}, { immediate: true })

// FDAW-409: ?tab= picks the tab before the strip has its final width; keep it in view (FDAW-362 round 3).
const findingTabsRef = ref<TabsScrollInst | null>(null)
useTabsActiveInView(findingTabsRef, activeTab)

function onTabChange(val: TabKey) {
    router.replace({ query: { ...route.query, tab: val } })
}
</script>

<style scoped>
.finding-analysis-page {
    padding: 0 16px;
}
</style>
