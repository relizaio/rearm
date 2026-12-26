<template>
    <div class="repositoryPropertiesTable">
        <p v-if="properties === null" class="muted" data-testid="properties-not-readable">{{ NOT_READABLE }}</p>
        <p v-else-if="!properties.length" class="muted" data-testid="properties-empty">{{ NO_PROPERTIES }}</p>
        <template v-else>
            <n-table size="small" :single-line="false">
                <thead>
                    <tr><th>Key</th><th>Value</th><th>Source</th><th>Synced at</th></tr>
                </thead>
                <tbody>
                    <tr v-for="(p, i) in properties" :key="i" data-testid="property-row">
                        <td>{{ p.key }}</td>
                        <td>{{ p.value }}</td>
                        <td :title="p.source">{{ sourceLabel(p.source) }}</td>
                        <td :title="p.syncedAt">
                            {{ commonFunctions.dateDisplay(p.syncedAt) }}
                            <n-tag v-if="staleness[i].stale" type="warning" size="small" :title="staleTagTitle(staleness[i].days)"
                                data-testid="stale-tag">{{ STALE_TAG_LABEL }}</n-tag>
                        </td>
                    </tr>
                </tbody>
            </n-table>
            <n-space v-if="canClear" class="clearButtons">
                <n-button v-for="s in sourcesWithRows" :key="s.value" size="small" type="warning" ghost
                    :data-testid="'clear-' + s.value" @click="emit('clear', s.value)">Clear {{ s.label }}</n-button>
            </n-space>
        </template>
    </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { NButton, NSpace, NTable, NTag } from 'naive-ui'
import commonFunctions from '@/utils/commonFunctions'
import { NOT_READABLE, NO_PROPERTIES, PROPERTY_SOURCES, sourceLabel } from '@/utils/propertyPatterns'
import { STALE_TAG_LABEL, isPropertySetStale, staleDays, staleTagTitle } from '@/utils/propertyStaleness'

// A repository's properties, read-only, in the server's order (source, key, value). Keys and values are text only.
// The Clear buttons are a convenience for org admins; the server checks the permission again.
const props = defineProps<{ properties: any[] | null, canClear: boolean }>()
const emit = defineEmits<{ (e: 'clear', source: string): void }>()

// The stale tag of each row: the browser clock is read once for the whole table (synced-at is the server's time).
const staleness = computed(() => {
    const nowMs = Date.now()
    return (props.properties || []).map((p: any) => ({
        stale: isPropertySetStale(p.syncedAt, nowMs),
        days: staleDays(p.syncedAt, nowMs)
    }))
})
const sourcesWithRows = computed(() => PROPERTY_SOURCES.filter(s => (props.properties || []).some((p: any) => p.source === s.value)))
</script>

<style scoped>
.muted { color: #777; }
.clearButtons { margin-top: 0.5rem; }
</style>
