<template>
    <div class="registry-hash-setting mt-4" data-testid="registry-hash-setting">
        <h5>{{ REGISTRY_HASH_LABEL }}</h5>
        <div v-if="loadError" data-testid="registry-hash-load-error" class="text-danger">
            {{ REGISTRY_HASH_UNREAD }}
            <n-button size="tiny" style="margin-left: 8px;" data-testid="registry-hash-retry" @click="read">Retry</n-button>
        </div>
        <template v-else-if="state">
            <n-space align="center">
                <n-switch data-testid="registry-hash-switch" :value="state.enabled" :disabled="disabled"
                    @update:value="(on: boolean) => save(on)" />
                <span data-testid="registry-hash-label">{{ REGISTRY_HASH_LABEL }}</span>
            </n-space>
            <div data-testid="registry-hash-help" class="text-muted registry-hash-line">{{ hasOlderFields ? REGISTRY_HASH_HELP_WITH_PATTERNS : REGISTRY_HASH_HELP }}</div>
            <div v-if="!state.available" data-testid="registry-hash-not-available" class="text-muted registry-hash-line">
                {{ REGISTRY_HASH_NOT_AVAILABLE }}</div>
            <div v-else-if="!isOrgAdmin" data-testid="registry-hash-admin-note" class="text-muted registry-hash-line">
                {{ REGISTRY_HASH_ADMIN_NOTE }}</div>
            <div v-if="!hasOlderFields" class="registry-hash-line" data-testid="registry-hash-patterns-moved">{{ SKIP_PATTERNS_MOVED }} {{ EXCLUSIONS_PLACE }}</div>
            <div v-else class="registry-hash-line">
                <div style="font-size: 13px; margin-bottom: 4px;">{{ REGISTRY_HASH_PATTERNS_LABEL }}</div>
                <n-input v-model:value="patternsText" type="textarea" :rows="4" :disabled="disabled"
                    placeholder="@acme/" data-testid="registry-hash-patterns" />
                <n-button size="small" style="margin-top: 6px;" :disabled="disabled || !patternsChanged"
                    data-testid="registry-hash-save" @click="save(state.enabled)">Save patterns</n-button>
            </div>
            <n-alert v-if="saveError" data-testid="registry-hash-error" type="error" :show-icon="true"
                class="registry-hash-line">{{ saveError }}</n-alert>
        </template>
    </div>
</template>

<script setup lang="ts">
// The organization's package registry hash setting in Organization Settings, Regulatory tab (task FDAW-168 3.11).
// Its own read (no-cache) and its own mutation, which sends the switch alone; the patterns are entries of the package
// exclusions. On a backend without these entries they are entered here and go with the switch. A refusal shows the
// server's sentence as text and leaves the read state. Disabled with the "not available" sentence while the installation
// does not offer the lookups, and for anyone but an organization administrator.
import { computed, onMounted, ref, watch } from 'vue'
import type { Ref } from 'vue'
import { NAlert, NButton, NInput, NSpace, NSwitch, useNotification } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { useOlderPatternFields } from '@/utils/packageExclusionsApi'
import { EXCLUSIONS_PLACE, SKIP_PATTERNS_MOVED } from '@/utils/packagePatterns'
import { REGISTRY_HASH_ADMIN_NOTE, REGISTRY_HASH_HELP, REGISTRY_HASH_HELP_WITH_PATTERNS, REGISTRY_HASH_LABEL,
    REGISTRY_HASH_NOT_AVAILABLE, REGISTRY_HASH_PATTERNS_LABEL, REGISTRY_HASH_SETTINGS_QUERY, REGISTRY_HASH_UNREAD,
    SET_REGISTRY_HASH_SETTINGS, SET_REGISTRY_HASH_SWITCH, parseSkipPatterns, registryHashSettingsOf, skipPatternsText } from '@/utils/registryHashSettings'
import type { RegistryHashSettingsState } from '@/utils/registryHashSettings'

const props = withDefaults(defineProps<{
    orgUuid?: string | null
    isOrgAdmin?: boolean
}>(), {
    orgUuid: null,
    isOrgAdmin: false,
})

const notification = useNotification()
const hasOlderFields = useOlderPatternFields(() => props.orgUuid)
const state: Ref<RegistryHashSettingsState | null> = ref(null)
const patternsText = ref('')
const loadError = ref(false)
const saving = ref(false)
const saveError: Ref<string | null> = ref(null)

const disabled = computed(() => !props.isOrgAdmin || !state.value?.available || saving.value)
const patternsChanged = computed(() => state.value !== null
    && skipPatternsText(parseSkipPatterns(patternsText.value)) !== skipPatternsText(state.value.skipPatterns))

function take (next: RegistryHashSettingsState) {
    state.value = next
    patternsText.value = skipPatternsText(next.skipPatterns)
}

async function read () {
    loadError.value = false
    state.value = null
    if (!props.orgUuid) return
    try {
        const resp: any = await graphqlClient.query({ query: REGISTRY_HASH_SETTINGS_QUERY,
            variables: { orgUuid: props.orgUuid }, fetchPolicy: 'no-cache' })
        const next = registryHashSettingsOf(resp?.data?.registryHashSettings)
        if (!next) {
            loadError.value = true
            return
        }
        take(next)
    } catch (err: any) {
        console.error(err)
        loadError.value = true
    }
}

async function save (enabled: boolean) {
    if (disabled.value) return
    saveError.value = null
    saving.value = true
    try {
        const resp: any = await graphqlClient.mutate(hasOlderFields.value
            ? { mutation: SET_REGISTRY_HASH_SETTINGS,
                variables: { orgUuid: props.orgUuid, enabled, skipPatterns: parseSkipPatterns(patternsText.value) },
                fetchPolicy: 'no-cache' }
            : { mutation: SET_REGISTRY_HASH_SWITCH, variables: { orgUuid: props.orgUuid, enabled }, fetchPolicy: 'no-cache' })
        const next = registryHashSettingsOf(resp?.data?.setRegistryHashSettings)
        if (next) take(next)
        notification.success({ content: 'Saved', duration: 2000 })
    } catch (err: any) {
        console.error(err)
        saveError.value = graphqlRefusalText(err)
    } finally {
        saving.value = false
    }
}

onMounted(read)
watch(() => props.orgUuid, read)
</script>

<style scoped>
.registry-hash-line {
    margin-top: 6px;
}
</style>
