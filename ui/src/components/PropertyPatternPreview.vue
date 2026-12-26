<template>
    <div class="propertyPatternPreview">
        <p data-testid="preview-summary">{{ preview.matches.length }} of {{ preview.componentsInScope }} components you can read match.</p>
        <n-table v-if="preview.matches.length" size="small" :single-line="false">
            <thead>
                <tr><th>Component</th><th>Branch</th><th>Status</th><th>Matched by</th></tr>
            </thead>
            <tbody>
                <tr v-for="(m, i) in preview.matches" :key="'m' + i" data-testid="preview-match">
                    <td>{{ m.component?.name }}</td>
                    <td>{{ m.branch?.name }}</td>
                    <td>{{ m.status }}</td>
                    <td>
                        <template v-if="m.matchedBy">
                            <div v-for="(e, j) in m.matchedBy" :key="j">{{ entryText(e) }}</div>
                        </template>
                        <span v-else class="muted">{{ VALUES_NOT_SHOWN }}</span>
                    </td>
                </tr>
            </tbody>
        </n-table>
        <template v-if="preview.nearMisses.length">
            <p class="nearMissesCaption">Near misses: components whose repository has a condition key with another value, or from a source this pattern does not accept.</p>
            <n-table size="small" :single-line="false">
                <thead>
                    <tr><th>Component</th><th>Entries</th></tr>
                </thead>
                <tbody>
                    <tr v-for="(n, i) in preview.nearMisses" :key="'n' + i" data-testid="preview-near-miss">
                        <td>{{ n.component?.name }}</td>
                        <td>
                            <div v-for="(e, j) in n.entries" :key="j">{{ entryText(e) }}</div>
                            <div v-if="n.entriesTruncated" class="muted">{{ ENTRIES_TRUNCATED }}</div>
                        </td>
                    </tr>
                </tbody>
            </n-table>
        </template>
        <p v-if="preview.nearMissesTruncated" class="muted">{{ NEAR_MISSES_TRUNCATED }}</p>
    </div>
</template>

<script setup lang="ts">
import { NTable } from 'naive-ui'
import { ENTRIES_TRUNCATED, NEAR_MISSES_TRUNCATED, VALUES_NOT_SHOWN, sourceLabel } from '@/utils/propertyPatterns'

// The preview of a property pattern, exactly as the server returned it: nothing is counted, joined or completed here,
// and every key, value and name is rendered as text.
defineProps<{ preview: any }>()

const entryText = (e: any): string => `${e.key} = ${e.value} (${sourceLabel(e.source)})`
</script>

<style scoped>
.muted { color: #777; }
.nearMissesCaption { margin-top: 0.75rem; }
</style>
