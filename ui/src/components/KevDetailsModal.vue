<template>
    <n-modal
        v-model:show="isVisible"
        preset="dialog"
        :show-icon="false"
        style="width: 640px;"
    >
        <template #header>
            <n-space align="center" :size="8">
                <n-tag type="error" size="small" :bordered="false">KEV</n-tag>
                <span>Known Exploited Vulnerability: {{ titleId }}</span>
                <span v-if="titleId !== findingId" data-testid="kev-finding-id">(finding {{ findingId }})</span>
            </n-space>
        </template>
        <n-spin :show="loading">
            <div v-if="record && primary">
                <!-- Without this the table layout squeezes the label cell to fit
                     the value and the longer labels below wrap mid-label. 200px
                     because the widest of them, "Ransomware campaign use",
                     shrink-to-fits at 199px -- the 160px used by
                     MitigationAttestationReview / VexProposalReview still wraps
                     it.

                     A width, NOT white-space: nowrap. nowrap makes 199px a hard
                     floor, and naive-ui's bordered wrapper is overflow: hidden
                     (descriptions/src/styles/index.cssr.mjs), so once the dialog
                     is narrower than the table it clips values with no scrollbar
                     -- measured 41px cut off every value cell at a 320px
                     viewport, where nothing was clipped before. A specified
                     width is honoured when there is room and collapses when
                     there is not, so narrow viewports degrade to the old
                     cosmetic wrap instead of losing content. -->
                <n-descriptions
                    label-placement="left"
                    :column="1"
                    bordered
                    size="small"
                    :label-style="{ width: '200px' }"
                >
                    <n-descriptions-item v-if="primary.vulnerabilityName" label="Name">
                        {{ primary.vulnerabilityName }}
                    </n-descriptions-item>
                    <n-descriptions-item v-if="primary.vendorProject" label="Vendor / Project">
                        {{ primary.vendorProject }}
                    </n-descriptions-item>
                    <n-descriptions-item v-if="primary.product" label="Product">
                        {{ primary.product }}
                    </n-descriptions-item>
                    <n-descriptions-item v-if="primary.dateAdded" label="Added to KEV">
                        {{ primary.dateAdded }}
                    </n-descriptions-item>
                    <n-descriptions-item v-if="primary.dueDate" label="Remediation due (FCEB)">
                        {{ primary.dueDate }}
                    </n-descriptions-item>
                    <n-descriptions-item label="Ransomware campaign use">
                        <n-space align="center" :size="6">
                            <n-tag :type="ransomware.type" size="small" :bordered="false">{{ ransomware.label }}</n-tag>
                            <template v-for="c in campaigns" :key="c.name">
                                <a
                                    v-if="c.url"
                                    :href="c.url"
                                    target="_blank"
                                    rel="noopener noreferrer"
                                    @click.prevent="openExternalLink(c.url)"
                                >{{ c.name }}</a>
                                <span v-else>{{ c.name }}</span>
                            </template>
                        </n-space>
                    </n-descriptions-item>
                    <n-descriptions-item label="Reported by">
                        <n-space :size="6" align="center">
                            <template v-for="a in record.assertions" :key="a.source">
                                <n-tag
                                    :type="a.revokedDate ? 'warning' : 'success'"
                                    size="small"
                                    :bordered="false"
                                >
                                    {{ a.source }}{{ a.revokedDate ? ` · revoked ${formatDate(a.revokedDate)}` : '' }}
                                </n-tag>
                            </template>
                        </n-space>
                    </n-descriptions-item>
                    <n-descriptions-item v-if="primary.cwes && primary.cwes.length > 0" label="CWEs">
                        <n-space :size="4">
                            <template v-for="cwe in primary.cwes" :key="cwe">
                                <a
                                    v-if="cweUrlFor(cwe)"
                                    :href="cweUrlFor(cwe)!"
                                    target="_blank"
                                    rel="noopener noreferrer"
                                    @click.prevent="openExternalLink(cweUrlFor(cwe)!)"
                                >{{ cwe }}</a>
                                <span v-else>{{ cwe }}</span>
                            </template>
                        </n-space>
                    </n-descriptions-item>
                    <n-descriptions-item v-if="primary.shortDescription" label="Description">
                        {{ primary.shortDescription }}
                    </n-descriptions-item>
                    <n-descriptions-item v-if="primary.requiredAction" label="Required action">
                        {{ primary.requiredAction }}
                    </n-descriptions-item>
                    <n-descriptions-item v-if="primary.notes" label="Notes">
                        {{ primary.notes }}
                    </n-descriptions-item>
                </n-descriptions>
                <n-space style="margin-top: 12px;" :size="16">
                    <a
                        v-if="hasCisa"
                        :href="cisaCatalogUrl"
                        target="_blank"
                        rel="noopener noreferrer"
                        @click.prevent="openExternalLink(cisaCatalogUrl)"
                    >View in CISA KEV catalog</a>
                    <a
                        v-if="osvUrl"
                        :href="osvUrl"
                        target="_blank"
                        rel="noopener noreferrer"
                        @click.prevent="openExternalLink(osvUrl!)"
                    >View on osv.dev</a>
                </n-space>
            </div>
            <n-empty
                v-else-if="loadError && !loading"
                description="Failed to load KEV details. Please try again."
                style="padding: 24px 0;"
            />
            <n-empty
                v-else-if="!loading"
                :description="notListedText"
                style="padding: 24px 0;"
            />
        </n-spin>
    </n-modal>
</template>

<script lang="ts">
export default {
    name: 'KevDetailsModal'
}
</script>

<script lang="ts" setup>
import { computed, ref, watch } from 'vue'
import { NModal, NSpin, NSpace, NTag, NDescriptions, NDescriptionsItem, NEmpty } from 'naive-ui'
import { fetchKevRecordDetails, kevLookupIds, MAX_KEV_LOOKUPS } from '@/utils/kevService'
import type { KevFinding, KevRecordDetails, KevSourceAssertion } from '@/utils/kevService'
import { cweUrlFor, openExternalLink, osvUrlFor } from '@/utils/findingUtils'

interface Props {
    show: boolean
    orgUuid: string
    finding: KevFinding | null
}

const props = defineProps<Props>()

const emit = defineEmits<{
    'update:show': [value: boolean]
}>()

const isVisible = computed({
    get: () => props.show,
    set: (value: boolean) => emit('update:show', value)
})

const loading = ref(false)
const loadError = ref(false)
const record = ref<KevRecordDetails | null>(null)

const findingId = computed(() => props.finding?.id || '')

// The CVE a catalog lists, which can be an alias of the finding or the CVE inside its id.
const titleId = computed(() => record.value?.cveId || findingId.value)

const lookupIds = computed(() => kevLookupIds(props.finding))

const notListedText = computed(() => lookupIds.value.length > MAX_KEV_LOOKUPS
    ? `This vulnerability has ${lookupIds.value.length} CVE ids. None of the first ${MAX_KEV_LOOKUPS} is listed by a KEV catalog of this organization; the others were not checked here.`
    : 'No KEV catalog of this organization lists this vulnerability. No source is recorded for this mark.')

// Descriptive fields come from the first active assertion (else the first
// of any), since several sources may describe the same CVE.
const primary = computed<KevSourceAssertion | null>(() => {
    const list = record.value?.assertions || []
    if (list.length === 0) return null
    return list.find(a => !a.revokedDate) || list[0]
})

const ransomware = computed(() => {
    switch (record.value?.ransomwareStatus) {
    case 'KNOWN': return { type: 'error' as const, label: 'Known' }
    case 'UNKNOWN': return { type: 'default' as const, label: 'No known use' }
    default: return { type: 'default' as const, label: 'Not reported' }
    }
})

const campaigns = computed(() => primary.value?.ransomwareCampaigns || [])

const hasCisa = computed(() => (record.value?.assertions || []).some(a => a.source === 'CISA'))

const cisaCatalogUrl = computed(() =>
    `https://www.cisa.gov/known-exploited-vulnerabilities-catalog?search_api_fulltext=${encodeURIComponent(titleId.value)}`)

const osvUrl = computed(() => titleId.value ? osvUrlFor(titleId.value) : null)

function formatDate(iso: string): string {
    return iso.length >= 10 ? iso.slice(0, 10) : iso
}

// Token guards against a stale in-flight response landing after the
// modal was closed or reopened for a different finding.
let fetchToken = 0

watch([() => props.show, () => props.finding], async ([shown]) => {
    const token = ++fetchToken
    loading.value = false
    if (!shown) return
    record.value = null
    loadError.value = false
    if (!props.orgUuid || lookupIds.value.length === 0) {
        // Nothing was asked, so nothing can be said about a listing.
        loadError.value = true
        return
    }
    loading.value = true
    try {
        for (const id of lookupIds.value.slice(0, MAX_KEV_LOOKUPS)) {
            const result = await fetchKevRecordDetails(props.orgUuid, id)
            if (token !== fetchToken) return
            if (result?.assertions?.length) {
                record.value = result
                break
            }
        }
    } catch (err) {
        console.error('Error fetching KEV record details:', err)
        if (token === fetchToken) loadError.value = true
    } finally {
        if (token === fetchToken) loading.value = false
    }
})
</script>
