<template>
    <div v-if="text" class="dtrack-unassigned-banner" data-testid="dtrack-unassigned-banner">
        <n-alert type="warning" :show-icon="true">{{ text }}</n-alert>
    </div>
</template>

<script setup lang="ts">
// The banner of an organization that nobody scans although the installation runs an internal Dependency-Track, for those
// who can change it. Asked again at every navigation, so that it follows an assignment made in System Settings, and after
// a change made on the Integrations page. A refusal or a failure shows nothing and logs nothing: a backend without
// the internal Dependency-Track refuses the query by design.
import { computed, ref, watch } from 'vue'
import { NAlert } from 'naive-ui'
import { useRoute } from 'vue-router'
import { useStore } from 'vuex'
import { mayReadOrgInstance, notScannedText, type DependencyTrackInstance } from '@/utils/internalDtrack'
import { readAssignment, scanningChanges } from '@/utils/internalDtrackApi'

const store = useStore()
const route = useRoute()
const org = computed((): string | undefined => store.getters.myorg?.uuid)
const text = ref<string | null>(null)
let newestRead = 0

watch(org, () => { text.value = null })
watch([org, () => route.fullPath, scanningChanges], load, { immediate: true })

async function load () {
    const read = ++newestRead
    let answer: DependencyTrackInstance | undefined
    if (mayReadOrgInstance(store.getters.myuser, org.value)) {
        try {
            answer = await readAssignment(org.value!)
        } catch { /* nothing is shown */ }
    }
    if (read === newestRead) text.value = notScannedText(answer)
}
</script>

<style scoped lang="scss">
.dtrack-unassigned-banner {
    margin: 8px 16px;
}
</style>
