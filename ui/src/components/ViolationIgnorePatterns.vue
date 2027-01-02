<template>
    <div data-testid="violation-ignore-patterns">
        <h5>Violation Ignore Regexes</h5>
        <p class="text-muted">Configure regex patterns to ignore specific violations. Matching violations will be excluded from reports. A pattern is compared with the purl of the component, not with its license, and must match all of it.</p>
        <n-form>
            <n-form-item v-if="hasOlderFields" label="License Violation Ignore Patterns" data-testid="license-ignore-patterns">
                <n-dynamic-input v-model:value="patterns.licenseViolationRegexIgnore" placeholder="Enter regex pattern" :min="0" />
            </n-form-item>
            <p v-else data-testid="license-patterns-moved">{{ LICENSE_PATTERNS_MOVED }} {{ EXCLUSIONS_PLACE }}</p>
            <n-form-item label="Security Violation Ignore Patterns">
                <n-dynamic-input v-model:value="patterns.securityViolationRegexIgnore" placeholder="Enter regex pattern" :min="0" />
            </n-form-item>
            <n-form-item label="Operational Violation Ignore Patterns">
                <n-dynamic-input v-model:value="patterns.operationalViolationRegexIgnore" placeholder="Enter regex pattern" :min="0" />
            </n-form-item>
            <n-space>
                <n-button type="primary" :loading="saving" data-testid="save-ignore-patterns" @click="save">Save Ignore Patterns</n-button>
            </n-space>
        </n-form>
    </div>
</template>

<script setup lang="ts">
// The regular expressions that hide security and operational violations of the organization. Those that hide license
// violations are entries of the package exclusions and are not sent from here, which leaves them as they are stored; only a
// backend without these entries has all three lists here.
import { ref, watch } from 'vue'
import gql from 'graphql-tag'
import { NButton, NDynamicInput, NForm, NFormItem, NSpace, useNotification } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { useOlderPatternFields } from '@/utils/packageExclusionsApi'
import { EXCLUSIONS_PLACE, LICENSE_PATTERNS_MOVED } from '@/utils/packagePatterns'

interface IgnorePatterns {
    licenseViolationRegexIgnore: string[]
    securityViolationRegexIgnore: string[]
    operationalViolationRegexIgnore: string[]
}

const props = defineProps<{
    org: string
    stored?: Partial<Record<keyof IgnorePatterns, string[] | null>> | null
}>()
const emit = defineEmits<{ saved: [stored: IgnorePatterns] }>()

const notification = useNotification()
const hasOlderFields = useOlderPatternFields(() => props.org)
const saving = ref(false)

const asPatterns = (stored: typeof props.stored): IgnorePatterns => ({
    licenseViolationRegexIgnore: [...stored?.licenseViolationRegexIgnore ?? []],
    securityViolationRegexIgnore: [...stored?.securityViolationRegexIgnore ?? []],
    operationalViolationRegexIgnore: [...stored?.operationalViolationRegexIgnore ?? []]
})
const patterns = ref(asPatterns(props.stored))

// another save of the settings answers the organization anew; what is typed here and not saved stays
watch(() => props.stored, (now, before) => {
    if (JSON.stringify(patterns.value) === JSON.stringify(asPatterns(before))) patterns.value = asPatterns(now)
})
watch(() => props.org, () => { patterns.value = asPatterns(props.stored) })

const UPDATE_IGNORE_VIOLATION = gql`
    mutation updateOrganizationIgnoreViolation($orgUuid: ID!, $ignoreViolation: IgnoreViolationInput!) {
        updateOrganizationIgnoreViolation(orgUuid: $orgUuid, ignoreViolation: $ignoreViolation) {
            uuid
            ignoreViolation {
                licenseViolationRegexIgnore
                securityViolationRegexIgnore
                operationalViolationRegexIgnore
            }
        }
    }`

async function save () {
    const { licenseViolationRegexIgnore, ...others } = patterns.value
    saving.value = true
    try {
        const resp = await graphqlClient.mutate<any>({
            mutation: UPDATE_IGNORE_VIOLATION,
            variables: { orgUuid: props.org, ignoreViolation: hasOlderFields.value ? { licenseViolationRegexIgnore, ...others } : others },
            fetchPolicy: 'no-cache'
        })
        const result = resp.data?.updateOrganizationIgnoreViolation
        if (result) {
            if (result.ignoreViolation) emit('saved', result.ignoreViolation)
            notification.success({ content: 'Violation ignore patterns updated successfully.', meta: 'Ignore Patterns Saved', duration: 3500, keepAliveOnHover: true })
        } else {
            notification.warning({ content: 'Save completed but no response received.', meta: 'Save Warning', duration: 3500, keepAliveOnHover: true })
        }
    } catch (err: any) {
        notification.error({ content: err.message || 'Failed to save violation ignore patterns.', meta: 'Save Failed', duration: 3500, keepAliveOnHover: true })
    } finally {
        saving.value = false
    }
}
</script>
