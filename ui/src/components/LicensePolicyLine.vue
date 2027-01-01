<template>
    <div data-testid="dtrack-license-policy">
        {{ policySummary(policy) }}
        <template v-if="policy">
            {{ lastChangedText(policy) }}
            <template v-if="policy.status === 'ACTIVE'">
                {{ syncStateText(policy, sharing === 'SHARED') }}
                <n-button text type="primary" size="tiny" data-testid="view-license-policy" @click="showing = true">View</n-button>
                <LicensePolicyView v-model:show="showing" :policy="policy" :sharing="sharing" />
            </template>
        </template>
    </div>
</template>

<script lang="ts" setup>
// The license policy that applies to an organization, for those who cannot edit it: what it says and when it was last
// changed, in a line, and the entries on request.
import { ref } from 'vue'
import { NButton } from 'naive-ui'
import LicensePolicyView from './LicensePolicyView.vue'
import type { InternalDtrackSharing } from '@/utils/internalDtrack'
import { lastChangedText, policySummary, syncStateText, type LicensePolicy } from '@/utils/licensePolicy'

defineProps<{ policy: LicensePolicy | null, sharing?: InternalDtrackSharing | null }>()

const showing = ref(false)
</script>
