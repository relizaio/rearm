<template>
    <n-modal :show="show" preset="card" title="License policy" style="width: 720px; max-width: 95vw;" @update:show="emit('update:show', $event)">
        <div data-testid="license-policy-view">
            <p>{{ MEMBER_HINT }}</p>
            <p>{{ UNLISTED_RULE[policy.unlistedLicenses] ?? policy.unlistedLicenses }}</p>
            <p>{{ EXCEPTION_HINT }}</p>
            <LicensePolicyEntries :entries="policy.entries" />
        </div>
    </n-modal>
</template>

<script lang="ts" setup>
// The license policy that applies to an organization, for its members: read only.
import { NModal } from 'naive-ui'
import LicensePolicyEntries from './LicensePolicyEntries.vue'
import { EXCEPTION_HINT, MEMBER_HINT, UNLISTED_RULE, type LicensePolicy } from '@/utils/licensePolicy'

defineProps<{ show: boolean, policy: LicensePolicy }>()
const emit = defineEmits<{ (e: 'update:show', show: boolean): void }>()
</script>
