<template>
    <vulnerability-modal
        v-model:show="show"
        :component-name="release?.componentDetails?.name || ''"
        :version="release?.version || ''"
        :data="data"
        :loading="loading"
        :artifacts="artifacts"
        :org-uuid="findingsOrgUuid"
        :dtrack-project-uuids="dtrackProjectUuids"
        :release-uuid="release?.uuid || ''"
        :branch-uuid="release?.branch || ''"
        :component-uuid="release?.componentDetails?.uuid || ''"
        :component-type="release?.componentDetails?.type || ''"
        :artifact-view-only="false"
        :initial-severity-filter="severityFilter"
        :initial-type-filter="typeFilter"
        @refresh-data="onRefreshData"
    />
</template>

<script lang="ts" setup>
// The findings dialog of one release and its loading, opened by a click on a posture circle of a
// table that is not the branch release table (the instance view, TPF-297). It passes the props the
// branch table passes and loads the findings the same way. A failed load closes the dialog: an
// empty list left open would read as nothing found.
import { ref, type Ref } from 'vue'
import { useNotification } from 'naive-ui'
import VulnerabilityModal from '@/components/VulnerabilityModal.vue'
import { ReleaseVulnerabilityService } from '@/utils/releaseVulnerabilityService'
import { isForbidden, refusalOf } from '@/utils/upstream'

const props = defineProps<{
    orgUuid: string
}>()

const FORBIDDEN_SENTENCE = 'You do not have permission to view the findings of this release.'
const FAILED_SENTENCE = 'Failed to load vulnerability details for release'
const REFRESH_DELAY_MS = 3000

const notification = useNotification()

const show = ref(false)
const loading = ref(false)
const release: Ref<any> = ref(null)
const data: Ref<any> = ref([])
const artifacts: Ref<any[]> = ref([])
const findingsOrgUuid = ref('')
const dtrackProjectUuids: Ref<string[]> = ref([])
const severityFilter = ref('')
const typeFilter: Ref<string | string[]> = ref('')

// Each load takes a number; only the latest one may fill the dialog, so a slow answer for one
// release cannot show in the dialog of another.
let latestLoad = 0

async function open (target: any, severity: string = '', type: string | string[] = '') {
    const load = ++latestLoad
    release.value = target
    severityFilter.value = severity
    typeFilter.value = type
    loading.value = true
    show.value = true
    try {
        const result = await ReleaseVulnerabilityService.fetchReleaseVulnerabilityData(target.uuid, props.orgUuid)
        if (load !== latestLoad) return
        artifacts.value = result.artifacts
        findingsOrgUuid.value = result.orgUuid
        dtrackProjectUuids.value = result.dtrackProjectUuids
        data.value = result.vulnerabilityData
    } catch (err: any) {
        if (load !== latestLoad) return
        console.error('Error fetching release findings:', err)
        show.value = false
        data.value = []
        artifacts.value = []
        dtrackProjectUuids.value = []
        const sentence = isForbidden(refusalOf(err)) ? FORBIDDEN_SENTENCE : FAILED_SENTENCE
        notification.error({ content: sentence, meta: 'Error', duration: 3500, keepAliveOnHover: true })
    } finally {
        if (load === latestLoad) loading.value = false
    }
}

// After a triage in the dialog, load the same release again once the backend had time to apply it,
// as the branch release table does.
function onRefreshData () {
    const current = release.value
    if (!current) return
    loading.value = true
    setTimeout(() => { open(current) }, REFRESH_DELAY_MS)
}

defineExpose({ open })
</script>
