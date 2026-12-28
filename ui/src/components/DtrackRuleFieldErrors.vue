<template>
    <div v-for="(e, i) in errors" :key="i" class="rule-field-error" data-rule-error :data-testid="'rule-error-' + field">{{ ruleErrorText(e) }}</div>
</template>

<script lang="ts" setup>
// What is wrong with one field of a package rule, under that field.
import { ruleErrorText, type DtrackComponentRuleError } from '@/utils/dtrackRules'

defineProps<{ errors: DtrackComponentRuleError[], field: string }>()
</script>

<style scoped>
.rule-field-error {
    color: #d03050;
    white-space: pre-line;
}
</style>
