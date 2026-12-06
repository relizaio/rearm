<template>
    <n-select style="width: 260px;"
        :value="value || null"
        @update:value="(v: string | null) => emit('update:value', v)"
        :options="constants.ComplianceDocumentTypes"
        :fallback-option="complianceDocumentFallbackOption"
        :status="complianceDocumentStatus(value)"
        filterable
        placeholder="Choose a compliance document"
        data-testid="compliance-document-select" />
</template>

<script setup lang="ts">
// The picker of a COMPLIANCE_DOCUMENT identifier's value: a closed select over the TEA 1.0.0 values
// (no tag, so typed text can never become a value; typing only narrows the options). A stored value
// outside the list shows as text with a marker in the error state and can only be replaced or removed.
import { NSelect } from 'naive-ui'
import constants from '@/utils/constants'
import { complianceDocumentFallbackOption, complianceDocumentStatus } from '@/utils/complianceDocumentTypes'

defineProps<{ value?: string | null }>()
const emit = defineEmits<{ (e: 'update:value', value: string | null): void }>()
</script>
