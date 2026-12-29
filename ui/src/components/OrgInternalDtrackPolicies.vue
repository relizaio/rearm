<template>
    <div>
        <InternalDtrackLicensePolicy :org="org" :used-by="String(ruleSaves)" @instance="emit('instance', $event)" @outdated="outdated = true"
            @editing="isPolicyEdited = $event" @saved="policySaves++">
            <slot />
        </InternalDtrackLicensePolicy>
        <InternalDtrackComponentRules v-if="packageRules" :org="org" :follows="String(policySaves)" @instance="emit('instance', $event)"
            @outdated="outdated = true" @editing="isRuleEdited = $event" @saved="ruleSaves++" />
    </div>
</template>

<script lang="ts" setup>
// The license policy and the package rules of the internal Dependency-Track an organization is assigned to, for its
// administrators. They are applied together, so each is read again after a save of the other. The slot stands for a license
// policy that cannot be read.
import { ref, watch } from 'vue'
import type { DependencyTrackInstance } from '@/utils/internalDtrack'
import InternalDtrackComponentRules from './InternalDtrackComponentRules.vue'
import InternalDtrackLicensePolicy from './InternalDtrackLicensePolicy.vue'

defineProps<{
    org: string
    /** Whether this edition has package rules. */
    packageRules?: boolean
}>()
const emit = defineEmits<{
    /** The instance as one of the two last read it. */
    (e: 'instance', instance: DependencyTrackInstance): void
    /** The organization has left its instance, or uses it in another way, so the page around is to be read again. Not while an editor is open. */
    (e: 'outdated'): void
}>()

const policySaves = ref(0)
const ruleSaves = ref(0)
const outdated = ref(false)
const isPolicyEdited = ref(false)
const isRuleEdited = ref(false)

// reading the page again takes both blocks away for a moment, and with them what is typed in the editor of either
watch(() => outdated.value && !isPolicyEdited.value && !isRuleEdited.value, isDue => {
    if (!isDue) return
    outdated.value = false
    emit('outdated')
})
</script>
