<template>
    <div class="organization-changelog">
        <h2>Organization Changelog</h2>
        
        <ChangelogControls
            v-model:dateRange="dateRange"
            v-model:aggregationType="aggregationType"
            :aggregation-hint="'Applies to SBOM and Finding changes'"
            @apply="fetchChangelog"
        />
        
        <n-spin :show="loading">
            <div v-if="changelog">
                <div style="display: flex; justify-content: flex-end; margin-top: 16px;">
                    <n-button type="success" @click="handleExportPdf">
                        📄 Export PDF
                    </n-button>
                </div>
                
                <n-tabs v-model:value="activeTab" type="segment" animated style="margin-top: 4px;" v-tabs-a11y>
                    <n-tab-pane name="sbom" tab="📦 SBOM Changes">
                        <div v-if="aggregationType === 'NONE' && changelog.__typename === 'NoneOrganizationChangelog'">
                            <div v-for="component in changelog.components" :key="component.componentUuid">
                                <ComponentHeader
                                    :org-uuid="orgUuid"
                                    :component-uuid="component.componentUuid"
                                    :name="component.componentName"
                                />
                                <div v-for="branch in component.branches" :key="branch.branchUuid">
                                    <h4 class="branch-name">{{ branch.branchName }}</h4>
                                    <div v-for="release in branch.releases" :key="release.releaseUuid">
                                        <ReleaseHeader
                                            :uuid="release.releaseUuid"
                                            :version="release.version"
                                            :lifecycle="release.lifecycle"
                                        />
                                        <SbomChangesDisplay :sbom-changes="release.sbomChanges" />
                                    </div>
                                </div>
                            </div>
                        </div>
                        
                        <div v-else-if="aggregationType === 'AGGREGATED' && changelog.__typename === 'AggregatedOrganizationChangelog'">
                            <p class="aggregation-note">Aggregated across all components</p>
                            <SbomChangesDisplay :sbom-changes="changelog.sbomChanges" :show-attribution="true" />
                        </div>
                    </n-tab-pane>
                    
                    <n-tab-pane name="findings" tab="🔒 Finding Changes">
                        <div v-if="aggregationType === 'NONE' && changelog.__typename === 'NoneOrganizationChangelog'">
                            <!-- Re-scan-driven changes (e.g. a newly published advisory matching
                                 already-shipped releases) never show in the pairwise per-release
                                 diffs below - both sides of every consecutive diff carry the
                                 finding, so they cancel out. Surface them from the event stream,
                                 same as the component-scope NONE view (ChangelogView). -->
                            <div v-if="changelog.overTimeFindingChanges && changelog.overTimeFindingChanges.length > 0" class="over-time-section">
                                <h3 class="over-time-heading">Changes detected by re-scans</h3>
                                <OverTimeFindingChanges
                                    :over-time-finding-changes="changelog.overTimeFindingChanges"
                                    :org-uuid="orgUuid"
                                />
                            </div>
                            <div v-for="component in changelog.components" :key="component.componentUuid">
                                <ComponentHeader
                                    :org-uuid="orgUuid"
                                    :component-uuid="component.componentUuid"
                                    :name="component.componentName"
                                />
                                <div v-for="branch in component.branches" :key="branch.branchUuid">
                                    <h4 class="branch-name">{{ branch.branchName }}</h4>
                                    <div v-for="release in branch.releases" :key="release.releaseUuid">
                                        <ReleaseHeader
                                            :uuid="release.releaseUuid"
                                            :version="release.version"
                                            :lifecycle="release.lifecycle"
                                        />
                                        <FindingChangesDisplay :finding-changes="release.findingChanges" :org-uuid="orgUuid" />
                                    </div>
                                </div>
                            </div>
                        </div>
                        
                        <div v-else-if="aggregationType === 'AGGREGATED' && changelog.__typename === 'AggregatedOrganizationChangelog'">
                            <p class="aggregation-note">Aggregated across all components</p>
                            <FindingChangesDisplayWithAttribution :finding-changes="changelog.findingChanges" :show-attribution="true" :org-uuid="orgUuid" :over-time-finding-changes="changelog.overTimeFindingChanges" :date-from="dateFrom" :date-to="dateTo" :perspective-uuid="perspectiveUuid" />
                        </div>
                    </n-tab-pane>
                </n-tabs>
            </div>
            
            <div v-else-if="!loading">
                <n-tabs type="segment" animated style="margin-top: 20px;" v-tabs-a11y>
                    <n-tab-pane name="sbom" tab="📦 SBOM Changes">
                        <p class="no-data-hint">No changelog data available for the selected date range</p>
                    </n-tab-pane>
                    <n-tab-pane name="findings" tab="🔒 Finding Changes">
                        <FindingChangesDisplayWithAttribution />
                    </n-tab-pane>
                </n-tabs>
            </div>
        </n-spin>
    </div>
</template>

<script lang="ts">
export default {
    name: 'OrganizationChangelogView'
}
</script>

<script lang="ts" setup>
import { ref, onMounted, watch, Ref, computed } from 'vue'
import { NTabs, NTabPane, NSpin, NButton, useNotification } from 'naive-ui'
import { vTabsA11y } from '@/utils/tabsA11y'
import { useStore } from 'vuex'
import {
    ChangelogControls,
    FindingChangesDisplay,
    FindingChangesDisplayWithAttribution,
    SbomChangesDisplay,
    ComponentHeader,
    ReleaseHeader,
    OverTimeFindingChanges
} from './changelog'
import { fetchOrganizationChangelogByDate } from '../utils/changelogQueries'
import type { OrganizationChangelog } from '../types/changelog-sealed'
import { exportChangelogToPdf } from '../utils/changelogPdfExport'
import type { ChangelogTab } from '../utils/changelogPdfExport'

interface Props {
    orgUuid: string
    perspectiveUuid?: string
}

const props = defineProps<Props>()

const dateRange: Ref<[number, number]> = ref([
    Date.now() - 7 * 24 * 60 * 60 * 1000,
    Date.now()
])

const aggregationType: Ref<'NONE' | 'AGGREGATED'> = ref('AGGREGATED')
const loading: Ref<boolean> = ref(false)
const changelog: Ref<OrganizationChangelog | null> = ref(null)

// Drill-down window bound to the currently-loaded changelog (updated on fetch so
// the "+N more" / timeline drawers query the same range that was displayed).
const dateFrom = ref('')
const dateTo = ref('')

const fetchChangelog = async () => {
    loading.value = true
    try {
        dateFrom.value = new Date(dateRange.value[0]).toISOString()
        dateTo.value = new Date(dateRange.value[1]).toISOString()

        const params = {
            orgUuid: props.orgUuid,
            perspectiveUuid: props.perspectiveUuid,
            dateFrom: dateFrom.value,
            dateTo: dateTo.value,
            aggregated: aggregationType.value as 'NONE' | 'AGGREGATED',
            timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone
        }
                
        const result = await fetchOrganizationChangelogByDate(params)
        changelog.value = result
        
    } catch (error) {
        console.error('Error fetching organization changelog:', error)
        changelog.value = null
    } finally {
        loading.value = false
    }
}

onMounted(() => {
    fetchChangelog()
})

watch(aggregationType, () => {
    fetchChangelog()
})

const activeTab = ref<string>('sbom')
const store = useStore()
const notification = useNotification()
const myorg = computed(() => store.getters.myorg)

function handleExportPdf() {
    if (!changelog.value) return
    
    const from = new Date(dateRange.value[0]).toLocaleDateString('en-CA')
    const to = new Date(dateRange.value[1]).toLocaleDateString('en-CA')
    const dateRangeStr = `${from} to ${to}`
    
    const result = exportChangelogToPdf({
        title: 'Organization Changelog',
        orgName: myorg.value?.name || 'Unknown',
        dateRange: dateRangeStr,
        aggregationType: aggregationType.value as 'NONE' | 'AGGREGATED',
        activeTab: activeTab.value as ChangelogTab,
        changelog: changelog.value,
        filenamePrefix: 'org-changelog'
    })
    
    if (!result.success) {
        notification.warning({ content: result.message || 'Export failed', duration: 3000 })
    }
}
</script>

<style scoped lang="scss">
.organization-changelog {
    padding: 16px;
    
    h2 {
        margin-bottom: 16px;
    }
    
    .branch-name {
        margin-top: 16px;
        margin-bottom: 8px;
        color: #666;
        font-weight: 600;
    }
    
    .aggregation-note {
        margin-bottom: 16px;
        font-style: italic;
        color: #666;
    }
    
    .no-data-hint {
        padding: 20px;
        text-align: center;
        color: #999;
        font-style: italic;
    }

    .over-time-section {
        margin-bottom: 24px;
        padding-bottom: 12px;
        border-bottom: 1px solid #e0e0e0;
    }

    .over-time-heading {
        margin-bottom: 4px;
    }
}
</style>
