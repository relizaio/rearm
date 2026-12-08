<template>
    <div class="release-fda-check-panel" data-testid="release-fda-check-panel">
        <n-space vertical>
            <n-space align="center">
                <n-button size="small" :loading="loading" data-testid="release-fda-check-rerun" @click="run(profileName)">
                    Check again
                </n-button>
                <n-select
                    v-if="check && check.profiles.length > 1"
                    size="small"
                    style="min-width: 200px"
                    data-testid="release-fda-check-profile"
                    :value="profileName"
                    :options="check.profiles.map(p => ({ label: p, value: p }))"
                    @update:value="onProfile"
                />
            </n-space>
            <n-text depth="3" data-testid="release-fda-check-read-only">{{ FDA_CHECK_READ_ONLY_TEXT }}</n-text>
            <n-spin v-if="loading && !check" size="small" />
            <n-alert v-if="error" type="error" :show-icon="false" data-testid="release-fda-check-error">{{ error }}</n-alert>
            <!-- FDAW-197 r2 T-4: its own n-space, so the v-if keys below do not collide with the spin and the error
                 alert above when the outer n-space flattens its children. -->
            <n-space v-if="check && !error" vertical data-testid="release-fda-check-body">
                <n-alert v-if="check.message" type="info" :show-icon="false" data-testid="release-fda-check-message">
                    {{ check.message }}
                </n-alert>
                <div v-if="headline" class="release-fda-check-headline" data-testid="release-fda-check-headline">{{ headline }}</div>
                <div v-for="g in groupList" :key="g.key" :data-testid="`release-fda-check-group-${g.key}`">
                    <h4>{{ g.title }}</h4>
                    <div v-for="row in g.rows" :key="row.rule" class="release-fda-check-row" data-testid="release-fda-check-row">
                        <n-icon :color="outcomeColor(row)" size="16" class="release-fda-check-icon">
                            <component :is="outcomeIcon(row)" />
                        </n-icon>
                        <span>{{ row.text }}</span>
                    </div>
                </div>
                <div v-for="note in check.notes" :key="note" data-testid="release-fda-check-note">
                    <n-text depth="3">{{ note }}</n-text>
                </div>
            </n-space>
        </n-space>
    </div>
</template>

<script lang="ts" setup>
// FDAW-197 3.6: the release's FDA check, the fda profile's readiness check of the newest versioned release SBOM,
// read-only. The query runs when the tab is first shown and on Check again, never on a poll; a profile select
// appears when the release has more than one release SBOM profile. No row has a button, link or verb.
// ReleaseView mounts the panel once (display-directive show:lazy, r2 T-5), so a return to the tab keeps the answer
// and the chosen profile; another release in the same view starts over on the default profile.
import { computed, onMounted, ref, watch } from 'vue'
import { NAlert, NButton, NIcon, NSelect, NSpace, NSpin, NText } from 'naive-ui'
import { AlertCircle, CircleCheck, CircleX } from '@vicons/tabler'
import graphqlClient from '@/utils/graphql'
import { FDA_CHECK_READ_ONLY_TEXT, RELEASE_FDA_CHECK, fdaCheckErrorText, fdaCheckHeadline, fdaCheckRows } from '@/utils/releaseFdaCheck'
import type { ReleaseFdaCheck, ReleaseFdaCheckRow } from '@/utils/releaseFdaCheck'

const props = defineProps<{ releaseUuid: string }>()

const check = ref<ReleaseFdaCheck | null>(null)
const error = ref<string | null>(null)
const loading = ref(false)
const profileName = ref<string | null>(null)
let currentRun = 0

const headline = computed(() => (check.value ? fdaCheckHeadline(check.value) : ''))
const groupList = computed(() => {
    const g = fdaCheckRows(check.value)
    return [
        { key: 'must-fix', title: 'Must fix', rows: g.mustFix },
        { key: 'review', title: 'Review', rows: g.review },
        { key: 'passed', title: 'Passed', rows: g.passed },
    ].filter(x => x.rows.length > 0)
})

function outcomeIcon (row: ReleaseFdaCheckRow) {
    if (row.outcome === 'PASS') return CircleCheck
    return row.severity === 'REVIEW' ? AlertCircle : CircleX
}

function outcomeColor (row: ReleaseFdaCheckRow): string {
    if (row.outcome === 'PASS') return '#18a058'
    return row.severity === 'REVIEW' ? '#f0a020' : '#d03050'
}

async function run (name: string | null) {
    const mine = ++currentRun
    loading.value = true
    error.value = null
    try {
        const resp: any = await graphqlClient.query({
            query: RELEASE_FDA_CHECK,
            variables: { release: props.releaseUuid, profileName: name },
            fetchPolicy: 'no-cache',
        })
        if (mine !== currentRun) return
        check.value = resp.data.releaseFdaCheck
        profileName.value = check.value?.profileName ?? name
    } catch (e) {
        if (mine !== currentRun) return
        error.value = fdaCheckErrorText(e)
    } finally {
        if (mine === currentRun) loading.value = false
    }
}

function onProfile (value: string) {
    profileName.value = value
    run(value)
}

onMounted(() => run(null))

watch(() => props.releaseUuid, () => {
    check.value = null
    profileName.value = null
    run(null)
})
</script>

<style scoped>
.release-fda-check-row {
    display: flex;
    align-items: flex-start;
    gap: 6px;
    margin: 2px 0;
}
.release-fda-check-icon {
    margin-top: 2px;
}
.release-fda-check-headline {
    font-weight: 600;
}
</style>
