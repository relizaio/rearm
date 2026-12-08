<template>
    <div v-if="line" class="overlay-rule-value" :data-testid="'overlay-rule-value-' + field.toLowerCase()">{{ line }}</div>
</template>

<script lang="ts" setup>
// FDAW-61 (ARCHITECTURE r3 3.4, F-3): the overlay editor's rule value line beside an empty manual value. The rule's
// supplier and name are free text any organization writer types, shown here to every user offered the editor, so
// the line is text interpolation only (no markup binding, no tooltip); ruleValueLine builds the string.
import { computed } from 'vue'
import { ruleValueLine, type RuleOverlayView } from '@/utils/overlayRules'

const props = defineProps<{
    ruleOverlay: RuleOverlayView | null | undefined
    field: 'SUPPLIER' | 'CLASSIFICATION'
    manual?: string | null
}>()

const line = computed((): string | null => ruleValueLine(props.ruleOverlay, props.field, props.manual))
</script>

<style scoped>
.overlay-rule-value {
    font-size: 12px;
    color: #666;
    margin-top: 4px;
}
</style>
