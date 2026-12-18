<template>
    <!-- What still needs this half's fact in this release (FDAW-171 3.3): a capped, read-only preview, not an
         editor. Every text is interpolated, never v-html: names and versions come from uploaded SBOMs. -->
    <div data-testid="bulk-needs" style="margin-bottom: 12px; font-size: 12px;">
        <n-spin v-if="loading" size="small" data-testid="bulk-needs-loading" />
        <n-alert v-else-if="error" type="error" :show-icon="false" style="font-size: 12px;">{{ error }}</n-alert>
        <div v-else-if="tooMany" data-testid="bulk-needs-too-many">{{ NEEDS_TOO_MANY_TEXT }}</div>
        <template v-else-if="summary">
            <div data-testid="bulk-needs-heading" style="font-weight: 600;">{{ summary.heading }}</div>
            <div v-if="summary.pending" data-testid="bulk-needs-pending" style="color: #8a8a8a;">
                {{ summary.pending }}</div>
            <div v-if="summary.shown.length" style="max-height: 160px; overflow-y: auto; margin: 4px 0;">
                <div v-for="r in summary.shown" :key="r.key + '|' + r.name + '|' + r.version"
                    data-testid="bulk-needs-row">{{ r.name }} {{ r.version }}</div>
            </div>
            <div v-if="summary.more > 0" data-testid="bulk-needs-more">and {{ summary.more }} more</div>
        </template>
        <div v-if="!loading && !error && other" data-testid="bulk-needs-other" style="color: #8a8a8a; margin-top: 4px;">
            {{ other }}</div>
        <div v-if="note" data-testid="bulk-needs-note" style="color: #8a8a8a; margin-top: 4px;">{{ note }}</div>
    </div>
</template>

<script lang="ts" setup>
import { NAlert, NSpin } from 'naive-ui'
import { NEEDS_TOO_MANY_TEXT } from '@/utils/bulkNeeds'
import type { NeedsSummary } from '@/utils/bulkNeeds'

defineProps<{
    summary: NeedsSummary | null
    loading?: boolean
    error?: string | null
    tooMany?: boolean
    note?: string | null
    other?: string | null
}>()
</script>
