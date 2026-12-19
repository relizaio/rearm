<template>
    <div v-if="line" class="overlay-document-value" :data-testid="'overlay-document-value-' + field">{{ line }}</div>
</template>

<script lang="ts" setup>
// FDAW-277 (FDAW-266 3.2.1): the editors' "In this release's SBOM" line beside a supplier, licence or description.
// The values are the uploaded SBOM's free text, so the line is text interpolation only (no markup binding, no
// tooltip); documentValueLine builds the string.
import { computed } from 'vue'
import { documentValueLine, type DocumentValueField, type DocumentValues } from '@/utils/documentValues'

const props = defineProps<{
    values: DocumentValues | null | undefined
    field: DocumentValueField
}>()

const line = computed((): string | null => documentValueLine(props.values, props.field))
</script>

<style scoped>
.overlay-document-value {
    font-size: 12px;
    color: #666;
    margin-top: 4px;
    word-break: break-word;
}
</style>
