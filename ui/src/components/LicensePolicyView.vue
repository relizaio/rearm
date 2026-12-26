<template>
    <n-modal :show="show" preset="card" title="License policy" style="width: 720px; max-width: 95vw;" @update:show="emit('update:show', $event)">
        <div data-testid="license-policy-view">
            <p>{{ memberHint(sharing) }}</p>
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
import { EXCEPTION_HINT, UNLISTED_RULE, memberHint, type LicensePolicy } from '@/utils/licensePolicy'
import type { InternalDtrackSharing } from '@/utils/internalDtrack'

defineProps<{
    show: boolean
    policy: LicensePolicy
    /** Whether other organizations can use the instance too; left out when the page does not know. */
    sharing?: InternalDtrackSharing | null
}>()
const emit = defineEmits<{ (e: 'update:show', show: boolean): void }>()
</script>
