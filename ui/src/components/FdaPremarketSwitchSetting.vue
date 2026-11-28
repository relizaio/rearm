<template>
    <div class="fda-premarket-switch-setting mt-4" data-testid="org-fda-premarket-switch">
        <h5>{{ label }}</h5>
        <n-space align="center">
            <n-switch data-testid="fda-premarket-switch" :value="fdaSwitch.on" :disabled="disabled"
                @update:value="change" />
            <span data-testid="fda-premarket-label">{{ label }}</span>
        </n-space>
        <div data-testid="fda-premarket-help" class="text-muted fda-premarket-line">{{ help }}</div>
        <div v-if="loaded && !fdaSwitch.available" data-testid="fda-premarket-not-available"
            class="text-muted fda-premarket-line">{{ NOT_AVAILABLE }}</div>
        <div v-else-if="!isOrgAdmin" data-testid="fda-premarket-admin-note" class="text-muted fda-premarket-line">
            {{ ADMIN_NOTE }}</div>
        <div v-if="loadError" data-testid="fda-premarket-load-error" class="text-danger fda-premarket-line">
            {{ UNREAD }}
            <n-button size="tiny" style="margin-left: 8px;" data-testid="fda-premarket-retry" @click="reload">Retry</n-button>
        </div>
        <n-alert v-if="saveError" data-testid="fda-premarket-error" type="error" :show-icon="true" class="fda-premarket-line">
            {{ saveError }}
        </n-alert>
    </div>
</template>

<script setup lang="ts">
// The organization's FDA premarket (preview) switch at the top of Organization Settings, Regulatory tab
// (task FDAW-164 3.11). Off by default; an organization administrator switches it on where the installation makes
// it available. Its own read (no-cache) and its own mutation; a refusal shows the server's sentence as text, and
// the page follows the answered state through the changed event.
import { computed, ref, toRef } from 'vue'
import { NAlert, NButton, NSpace, NSwitch, useNotification } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { fdaPremarketLabel, fdaPremarketSwitchOf, FdaPremarketSwitchState, SET_FDA_PREMARKET_SWITCH,
    useFdaPremarketSwitch } from '@/utils/fdaPremarketSwitch'

const NOT_AVAILABLE = 'Not available on this ReARM installation: the operator of the installation makes it available.'
const ADMIN_NOTE = 'An organization administrator changes this.'
const UNREAD = 'The setting could not be read.'

const props = withDefaults(defineProps<{
    orgUuid?: string | null
    isOrgAdmin?: boolean
    installationType?: string | null
}>(), {
    orgUuid: null,
    isOrgAdmin: false,
    installationType: null,
})

const emit = defineEmits<{ (e: 'changed', state: FdaPremarketSwitchState): void }>()

const notification = useNotification()
const { fdaSwitch, loaded, loadError, reload, apply } = useFdaPremarketSwitch(toRef(props, 'orgUuid'),
    toRef(props, 'installationType'))
const saving = ref(false)
const saveError = ref<string | null>(null)

const label = computed(() => fdaPremarketLabel(fdaSwitch.value.previewText))
const help = computed(() => 'Off by default.' + (fdaSwitch.value.previewText
    ? ' While on, every FDA premarket package of this organization says: ' + fdaSwitch.value.previewText
    : ''))
const disabled = computed(() => !props.isOrgAdmin || !loaded.value || !fdaSwitch.value.available || saving.value)

async function change (on: boolean) {
    if (disabled.value) return
    saveError.value = null
    saving.value = true
    try {
        const resp: any = await graphqlClient.mutate({ mutation: SET_FDA_PREMARKET_SWITCH,
            variables: { org: props.orgUuid, on }, fetchPolicy: 'no-cache' })
        const next = fdaPremarketSwitchOf(resp?.data?.setFdaPremarketSwitch)
        apply(next)
        emit('changed', next)
        notification.success({ content: 'Saved', duration: 2000 })
    } catch (err: any) {
        console.error(err)
        saveError.value = graphqlRefusalText(err)
    } finally {
        saving.value = false
    }
}
</script>

<style scoped>
.fda-premarket-line {
    margin-top: 6px;
}
</style>
