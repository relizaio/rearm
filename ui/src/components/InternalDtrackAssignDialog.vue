<template>
    <n-modal show preset="card" :title="`Assign an organization to ${name}`" style="width: 560px; max-width: 95vw;"
        :mask-closable="false" @update:show="emit('close')">
        <div class="assign" data-testid="assign-dialog">
            <div v-if="loadError" class="text-danger" data-testid="assign-load-error">{{ loadError }}</div>
            <div v-else-if="organizations && !offered.length" data-testid="assign-none">{{ NO_ORGANIZATION_TO_OFFER }}</div>
            <template v-else>
                <n-select v-model:value="chosen" filterable :loading="!organizations" :disabled="reading" :options="options"
                    placeholder="Pick an organization" data-testid="assign-select" />
                <div v-if="notListed.length" class="text-muted" data-testid="assign-not-listed">{{ notListedText(notListed) }}</div>
            </template>
            <div v-if="error" class="text-danger" data-testid="assign-error">{{ error }}</div>
            <n-space justify="end">
                <n-button data-testid="assign-cancel" @click="emit('close')">Cancel</n-button>
                <n-button type="primary" :disabled="!chosenOrganization || reading" :loading="reading" data-testid="assign-continue" @click="emit('chosen', chosenOrganization!)">Continue</n-button>
            </n-space>
        </div>
    </n-modal>
</template>

<script lang="ts" setup>
// Which organization to assign to an instance. The page that opens it asks for the confirmation and makes the change.
import { computed, onMounted, ref } from 'vue'
import { NButton, NModal, NSelect, NSpace } from 'naive-ui'
import constants from '@/utils/constants'
import graphqlClient from '@/utils/graphql'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import graphqlQueries from '@/utils/graphqlQueries'
import type { InternalDtrackInstance, InternalDtrackOrganization } from '@/utils/internalDtrack'
import { NO_ORGANIZATION_TO_OFFER, instanceOf, notListedText, organizationName } from '@/utils/internalDtrackAssignment'

interface Organization { uuid: string, name: string | null }

const props = defineProps<{
    name: string
    instances: InternalDtrackInstance[]
    /** those the page lists as not scanned; null while that is not known */
    unassigned: InternalDtrackOrganization[] | null
    /** the state is being read for the confirmation */
    reading: boolean
    error: string
}>()
const emit = defineEmits<{ (e: 'close'): void, (e: 'chosen', org: Organization): void }>()

/** null while it is loading */
const organizations = ref<Organization[] | null>(null)
const loadError = ref('')
const chosen = ref<string | null>(null)

const offered = computed(() => (organizations.value ?? [])
    // the placeholder of external projects is no organization anybody uses, and the server refuses it
    .filter(o => o.uuid !== constants.ExternalPublicComponentsOrg && instanceOf(props.instances, o.uuid)?.name !== props.name))
const options = computed(() => offered.value.map(o => {
    const on = instanceOf(props.instances, o.uuid)
    return { value: o.uuid, label: on ? `${organizationName(o)} (on ${on.name})` : organizationName(o) }
}).sort((a, b) => a.label.localeCompare(b.label)))
const notListed = computed(() => {
    const listed = props.unassigned
    return listed ? offered.value.filter(o => !instanceOf(props.instances, o.uuid) && !listed.some(u => u.uuid === o.uuid)) : []
})
const chosenOrganization = computed(() => offered.value.find(o => o.uuid === chosen.value))

onMounted(async () => {
    try {
        const resp = await graphqlClient.query<{ allOrganizations: Organization[] | null }>({
            query: graphqlQueries.AllOrganizationsGql,
            fetchPolicy: 'no-cache'
        })
        organizations.value = resp.data?.allOrganizations ?? []
    } catch (err: any) {
        // a backend that does not serve the list has nothing to offer; anything else is an error
        if (isSchemaDriftError(err)) organizations.value = []
        else loadError.value = graphqlRefusalText(err)
    }
})
</script>

<style scoped>
.assign {
    display: grid;
    gap: 12px;
    overflow-wrap: anywhere;
}
</style>
