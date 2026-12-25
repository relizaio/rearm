<template>
    <div v-if="isShown" class="dtrack-unassigned-banner" data-testid="dtrack-unassigned-banner">
        <n-alert type="warning" :show-icon="true">{{ UNASSIGNED_BANNER_TEXT }}</n-alert>
    </div>
</template>

<script setup lang="ts">
// The banner of an organization that nobody scans although the installation runs an internal Dependency-Track, for those
// who can change it. Asked again at every navigation, so that it follows an assignment made in System Settings and an
// integration deleted on the Integrations page. A refusal or a failure shows nothing and logs nothing: a backend without
// the internal Dependency-Track refuses the query by design.
import { computed, ref, watch } from 'vue'
import { NAlert } from 'naive-ui'
import { useRoute } from 'vue-router'
import { useStore } from 'vuex'
import graphqlClient from '@/utils/graphql'
import { DEPENDENCY_TRACK_ASSIGNMENT_QUERY, UNASSIGNED_BANNER_TEXT, isNotScanned, mayReadOrgInstance, type DependencyTrackInstance } from '@/utils/internalDtrack'

const store = useStore()
const route = useRoute()
const org = computed((): string | undefined => store.getters.myorg?.uuid)
const isShown = ref(false)
let newestRead = 0

watch(org, () => { isShown.value = false })
watch([org, () => route.fullPath], load, { immediate: true })

async function load () {
    const read = ++newestRead
    let answer: DependencyTrackInstance | undefined
    if (mayReadOrgInstance(store.getters.myuser, org.value)) {
        try {
            const resp = await graphqlClient.query<{ dependencyTrackInstance: DependencyTrackInstance }>({
                query: DEPENDENCY_TRACK_ASSIGNMENT_QUERY,
                variables: { org: org.value },
                fetchPolicy: 'no-cache'
            })
            answer = resp.data?.dependencyTrackInstance
        } catch { /* nothing is shown */ }
    }
    if (read === newestRead) isShown.value = isNotScanned(answer)
}
</script>

<style scoped lang="scss">
.dtrack-unassigned-banner {
    margin: 8px 16px;
}
</style>
