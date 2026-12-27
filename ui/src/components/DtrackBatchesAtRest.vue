<template>
    <div v-if="error" class="rest-batches rest-batches-error" data-testid="dtrack-batches-load-error">
        {{ error }}
        <n-button size="tiny" :loading="loading" data-testid="dtrack-batches-retry" @click="emit('refresh')">Try again</n-button>
    </div>
    <n-alert v-else-if="batches.length" class="rest-batches" type="warning" :show-icon="false" data-testid="dtrack-batches-at-rest">
        <div class="rest-batches-title">
            {{ batches.length === 1 ? '1 batch of packages is at rest' : `${batches.length} batches of packages are at rest` }}
        </div>
        <p>
            ReARM sends packages to Dependency-Track in batches. It does not have the current scan results of the packages below. An SBOM
            with one of them shows "Scan incomplete".
        </p>
        <section v-for="g in groups" :key="g.reason" :data-testid="'dtrack-batches-' + g.reason">
            <div class="rest-batches-title">{{ g.title }}</div>
            <p>{{ g.action }}</p>
            <!-- an organization can have hundreds: the list scrolls, also with the keyboard -->
            <ul class="rest-batches-list" tabindex="0" :aria-label="g.title">
                <li v-for="b in g.batches" :key="b.bucketIndex">{{ batchText(b) }}</li>
            </ul>
            <p v-if="g === lastAfterStop" data-testid="dtrack-batches-corrected-sbom">{{ CORRECTED_SBOM_NOTE }}</p>
        </section>
        <n-button size="small" :loading="loading" data-testid="dtrack-batches-refresh" @click="emit('refresh')">Refresh this list</n-button>
    </n-alert>
</template>

<script setup lang="ts">
/** The batches of packages at rest, for the administrators of an organization, with what to do for each reason. Nothing without one. */
import { computed } from 'vue'
import { NAlert, NButton } from 'naive-ui'
import { batchGroups, batchText, isRestAfterStop, CORRECTED_SBOM_NOTE, type BatchAtRest } from '@/utils/incompleteScan'

const props = defineProps<{
    batches: BatchAtRest[]
    loading: boolean
    /** why the list could not be read; empty when it was */
    error: string
}>()
const emit = defineEmits<{ refresh: [] }>()

const groups = computed(() => batchGroups(props.batches))
// the note is about the batches that rest after a stop, so it stands below the last group of them
const lastAfterStop = computed(() => groups.value.filter(g => isRestAfterStop(g.batches[0])).at(-1))
</script>

<style scoped>
.rest-batches {
    margin-top: 8px;
    font-size: 12.5px;
    line-height: 1.45;
    overflow-wrap: anywhere;
}
.rest-batches p { margin: 4px 0 8px; }
.rest-batches-title { font-weight: 600; }
.rest-batches-error { color: #d03050; }
.rest-batches-list {
    max-height: 160px;
    overflow-y: auto;
    margin: 0 0 10px;
    padding-left: 18px;
}
</style>
