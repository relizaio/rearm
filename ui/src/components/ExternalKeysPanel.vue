<template>
    <div class="external-keys-panel">
        <n-alert data-testid="external-keys-banner" type="warning" :closable="false" class="mt-4">
            External keys are meant for parties outside your organization. A party holding one can only read what this
            organization published on the Transparency Exchange API (TEA): no GraphQL, no downloads, no CLI. Hand the key id
            and a secret to the party; they exchange them for a token at:
            <div class="mt-2">
                <template v-if="tokenUrl">
                    <code data-testid="external-keys-token-url">{{ tokenUrl }}</code>
                    <n-button size="tiny" class="ml-2" data-testid="external-keys-token-url-copy" @click="copyTokenUrl">Copy</n-button>
                </template>
                <span v-else-if="proEdition" data-testid="external-keys-token-url-missing">
                    the organization's TEA id is minted when the first external key is created
                </span>
                <span v-else-if="discovery" data-testid="external-keys-not-served">{{ TEA_CE_NO_URL }}</span>
            </div>
        </n-alert>
        <div class="programmaticAccessBlock mt-4">
            <!-- The create icon right of the heading, as the component view's Branch heading has it. -->
            <h5 class="listHead" style="display: flex; align-items: center; gap: 8px;">
                <span>External Keys</span>
                <n-icon v-if="isOrgAdmin" class="clickable" data-testid="external-key-create" title="Create External Key" size="20"
                    @click="createExternalKey"><CirclePlus /></n-icon>
            </h5>
            <n-input v-model:value="externalKeysSearch" clearable class="mb-2" style="max-width: 460px"
                placeholder="Search keys by uuid, key id, holder or notes" data-testid="keys-search-externalKeys" />
            <n-spin :show="loading">
                <n-data-table data-testid="external-keys-table" :columns="externalKeyFields" :data="shownRows" :scroll-x="2740"
                    :row-key="(r: any) => r.uuid" class="table-hover">
                    <template #empty><n-empty data-testid="keys-empty-externalKeys" :description="keysEmptyText(externalKeysSearch)" /></template>
                </n-data-table>
            </n-spin>
        </div>
        <ApiKeyPermissionsModal v-model:show="showGrants" :api-key="grantsKey" :org-uuid="orgUuid" :notify="notify" @saved="reload" />
        <ApiKeyGroupMembershipModal v-model:show="showCustomers" kind="CUSTOMER" :api-key="customersKey" :groups="customerGroups"
            :org-uuid="orgUuid" :notify="notify" @saved="reload" />
    </div>
</template>

<script setup lang="ts">
/**
 * The External Keys sub-tab of Programmatic Access (task TEA-3): EXTERNAL keys, handed to a party
 * outside the organization, which exchange at the TEA token endpoint and read what the organization
 * published on TEA, nothing else. Pro only (the host gates it with teaProfilesAvailable), and it
 * reads its own documents, since the CE schema has none of these fields. Its own component for the
 * reason TeaOrgPanel is: OrgSettings is large enough.
 *
 * FDAW-25 3.12: a Customers column names the active customer groups holding each key, and an admin
 * sets them from the key's row (the membership modal in its CUSTOMER kind).
 */
import { computed, h, onMounted, ref, watch } from 'vue'
import { NAlert, NButton, NDataTable, NEmpty, NIcon, NInput, NSpin } from 'naive-ui'
import { CirclePlus, Key as KeyIcon, Pencil, Trash } from '@vicons/tabler'
import { useStore } from 'vuex'
import Swal from 'sweetalert2'
import graphqlClient from '@/utils/graphql'
import graphqlQueries from '@/utils/graphqlQueries'
import commonFunctions from '@/utils/commonFunctions'
import {
    apiKeyIdsColumn, apiKeyInstantSorter, apiKeySorters, apiKeyTypeColumn, createApiKeyControls, externalGrantsSummary,
    EXTERNAL_GRANTS_NONE, filterApiKeysBySearch, teaTokenUrl
} from '@/utils/apiKeyControls'
import { isProEdition } from '@/utils/editionCapabilities'
import { TEA_CE_NO_URL } from '@/utils/teaProfile'
import { uuidCopyColumn } from '@/utils/uuidCopyColumn'
import { escapeHtml } from '@/utils/escapeHtml'
import { apiKeyGroupsOfKey } from '@/utils/apiKeyGroupInput'
import { loadApiKeyGroups } from '@/utils/apiKeyGroupsQuery'
import { normalizeSearchTerm } from '@/utils/tableSearch'
import ApiKeyPermissionsModal from './ApiKeyPermissionsModal.vue'
import ApiKeyGroupMembershipModal from './ApiKeyGroupMembershipModal.vue'

const props = withDefaults(defineProps<{
    orgUuid: string
    notify: (type: 'success' | 'error' | 'warning' | 'info', title: string, content: string) => void
    isOrgAdmin?: boolean
}>(), {
    isOrgAdmin: false,
})

const HOLDER_NAME_MAX = 200

const store = useStore()
const loading = ref(false)
const rows = ref<any[]>([])
// the search box (task TPF-88): uuid, key id, holder and notes; the term lives in the panel, never in the URL
const externalKeysSearch = ref('')
const shownRows = computed(() => filterApiKeysBySearch(rows.value, externalKeysSearch.value, r => [r.holderName]))
/** The empty-table text: names the term when one is set, naive-ui's "No Data" otherwise. */
function keysEmptyText (raw: string): string { const t = normalizeSearchTerm(raw); return t ? `No keys match "${t}"` : 'No Data' }
const discovery = ref<any>(null)
const showGrants = ref(false)
const grantsKey = ref<any>(null)
// the organization's CUSTOMER groups (FDAW-25 3.12); supported false hides the column on a server without them
const customerGroups = ref<any[]>([])
const customersSupported = ref(false)
const showCustomers = ref(false)
const customersKey = ref<any>(null)

// The page passes no installation type, so the edition is read where the page reads it.
const proEdition = computed(() => isProEdition(store.getters.myuser?.installationType))
const tokenUrl = computed(() => teaTokenUrl(discovery.value?.apiBase))
const productUuids = computed(() => new Set<string>((store.getters.productsOfOrg(props.orgUuid) || []).map((p: any) => p.uuid)))

const fail = (e: any) => props.notify('error', 'Error', commonFunctions.parseGraphQLError(e.message))

async function reload () {
    loading.value = true
    try {
        const [keys, d]: any[] = await Promise.all([
            graphqlClient.query({ query: graphqlQueries.ExternalApiKeysGql, variables: { orgUuid: props.orgUuid }, fetchPolicy: 'no-cache' }),
            graphqlClient.query({ query: graphqlQueries.TeaOrgDiscoveryGql, variables: { org: props.orgUuid }, fetchPolicy: 'no-cache' }),
        ])
        rows.value = keys.data.externalApiKeys ?? []
        discovery.value = d.data.teaOrgDiscovery
    } catch (e: any) {
        console.error(e)
        fail(e)
    } finally {
        loading.value = false
    }
    await loadCustomerGroups()
}

/**
 * The CUSTOMER groups, after the keys: a failure here is notified and leaves the keys shown. The
 * column hides until a load succeeds again, so an empty list after a failure never reads as "no key
 * has a customer".
 */
async function loadCustomerGroups () {
    try {
        const r = await loadApiKeyGroups(graphqlClient, props.orgUuid, 'CUSTOMER')
        customerGroups.value = r.groups
        customersSupported.value = r.supported
    } catch (e: any) {
        console.error(e)
        customerGroups.value = []
        customersSupported.value = false
        fail(e)
    }
}

async function loadProducts () {
    try {
        await store.dispatch('fetchProducts', props.orgUuid)
    } catch (e: any) {
        // the grants summary then counts every COMPONENT grant as a component
        console.error(e)
    }
}

const controls = createApiKeyControls({
    notify: props.notify,
    reload,
    canManage: () => props.isOrgAdmin,
    canMint: () => props.isOrgAdmin,
    isAdmin: () => props.isOrgAdmin,
})

function fmtDate (d: any, empty: string): string {
    return d ? new Date(d).toLocaleString('en-CA') : empty
}

function holderNameError (v: string): string | null {
    const t = (v || '').trim()
    if (!t) return 'The holder name is required'
    if (t.length > HOLDER_NAME_MAX) return `At most ${HOLDER_NAME_MAX} characters`
    return null
}

async function createExternalKey () {
    const r = await Swal.fire({
        title: 'Create an external key',
        // eslint-disable-next-line no-restricted-syntax -- constants and the number HOLDER_NAME_MAX
        html: '<p style="text-align:left">The key id is created with no secret, for one party outside the organization.</p>'
            + '<label style="display:block;text-align:left;margin-top:8px">Holder (the outside party, required)</label>'
            + `<input id="swal-external-holder" class="swal2-input" style="width: 80%" maxlength="${HOLDER_NAME_MAX}">`
            + '<label style="display:block;text-align:left;margin-top:8px">Notes (optional)</label>'
            + '<textarea id="swal-external-notes" class="swal2-textarea" style="width: 80%"></textarea>',
        showCancelButton: true,
        confirmButtonText: 'Create',
        cancelButtonText: 'Cancel',
        preConfirm: () => {
            const holderName = (document.getElementById('swal-external-holder') as HTMLInputElement).value
            const notes = (document.getElementById('swal-external-notes') as HTMLTextAreaElement).value
            const err = holderNameError(holderName)
            if (err) { Swal.showValidationMessage(escapeHtml(err)); return false }
            return { holderName: holderName.trim(), notes: notes.trim() }
        }
    })
    if (!r.isConfirmed || !r.value) return
    const { holderName, notes } = r.value as { holderName: string, notes: string }
    try {
        await graphqlClient.mutate({
            mutation: graphqlQueries.CreateExternalApiKeyGql,
            variables: { orgUuid: props.orgUuid, holderName, notes: notes || null },
            fetchPolicy: 'no-cache'
        })
    } catch (e: any) {
        fail(e)
        return
    }
    await reload()
    await Swal.fire({
        title: 'External key created',
        icon: 'success',
        text: `Key id created with no secret. Mint its first secret from the Secrets column, set its grants, and hand the id and the secret to ${holderName}.`
    })
}

async function editHolderName (row: any) {
    const r = await Swal.fire({
        title: 'Holder of this external key',
        input: 'text',
        inputValue: row.holderName || '',
        inputAttributes: { maxlength: String(HOLDER_NAME_MAX) },
        showCancelButton: true,
        confirmButtonText: 'Save',
        cancelButtonText: 'Cancel',
        inputValidator: (v: string) => holderNameError(v)
    })
    if (!r.isConfirmed) return
    try {
        await graphqlClient.mutate({
            mutation: graphqlQueries.SetApiKeyHolderNameGql,
            variables: { apiKeyUuid: row.uuid, holderName: String(r.value).trim() },
            fetchPolicy: 'no-cache'
        })
        props.notify('success', 'Saved', 'Holder name saved')
        await reload()
    } catch (e: any) { fail(e) }
}

function openGrants (row: any) {
    grantsKey.value = commonFunctions.deepCopy(row)
    showGrants.value = true
}

function openCustomers (row: any) {
    customersKey.value = commonFunctions.deepCopy(row)
    showCustomers.value = true
}

const externalKeyFields = computed(() => [
    apiKeyTypeColumn,
    apiKeyIdsColumn(),
    { ...uuidCopyColumn({ what: 'Key UUID', testid: 'externalKeys-key-uuid', notify: props.notify }), width: 320 },
    {
        key: 'holderName', width: 220, title: 'Holder', sorter: apiKeySorters.holder,
        render: (row: any) => h('div', { style: 'display: flex; align-items: center;' }, [
            h('span', { 'data-testid': 'external-key-holder' }, row.holderName || ''),
            props.isOrgAdmin
                ? h(NIcon, { title: 'Rename the holder', class: 'icons clickable', size: 18, style: 'margin-left: 6px;',
                    'data-testid': 'external-key-holder-edit', onClick: () => editHolderName(row) }, { default: () => h(Pencil) })
                : null
        ])
    },
    {
        key: 'createdDate', width: 180, title: 'Created', render: (row: any) => fmtDate(row.createdDate, ''),
        sorter: apiKeyInstantSorter((r: any) => r.createdDate), defaultSortOrder: 'descend' as const
    },
    {
        key: 'accessDate', width: 180, title: 'Last Accessed', render: (row: any) => fmtDate(row.accessDate, 'Never'),
        sorter: apiKeyInstantSorter((r: any) => r.accessDate)
    },
    {
        key: 'grants', width: 260, title: 'Grants',
        render: (row: any) => {
            const summary = externalGrantsSummary(row.permissions?.permissions, props.orgUuid, productUuids.value)
            return h('span', { 'data-testid': 'external-key-grants', style: summary === EXTERNAL_GRANTS_NONE ? 'color: #f0a020;' : '' }, summary)
        }
    },
    ...(customersSupported.value ? [{
        key: 'customers', width: 220, title: 'Customers',
        render: (row: any) => {
            const names = apiKeyGroupsOfKey(customerGroups.value, row.uuid).map(g => g.name)
            return h('div', { style: 'display: flex; align-items: center;' }, [
                h('span', { 'data-testid': 'external-key-customers' }, names.length ? names.join(', ') : '\u2014'),
                props.isOrgAdmin
                    ? h(NIcon, { title: 'Set customers', class: 'icons clickable', size: 18, style: 'margin-left: 6px;',
                        'data-testid': 'external-key-customers-edit', onClick: () => openCustomers(row) }, { default: () => h(Pencil) })
                    : null
            ])
        }
    }] : []),
    { key: 'status', width: 200, title: 'Status', render: controls.statusCell },
    { key: 'secrets', width: 420, title: 'Secrets', render: controls.secretsCell },
    { key: 'notes', width: 180, title: 'Notes', sorter: apiKeySorters.notes },
    {
        key: 'controls', title: 'Manage',
        render: (row: any) => {
            if (!props.isOrgAdmin) return h('div')
            return h('div', [
                h(NIcon, { title: 'Set grants', class: 'icons clickable', size: 25, 'data-testid': 'external-key-grants-edit',
                    onClick: () => openGrants(row) }, { default: () => h(KeyIcon) }),
                h(NIcon, { title: 'Delete key', class: 'icons clickable', size: 25, 'data-testid': 'external-key-delete',
                    onClick: () => controls.deleteApiKey(row, 'this external key') }, { default: () => h(Trash) })
            ])
        }
    }
])

async function copyTokenUrl () {
    await navigator.clipboard.writeText(tokenUrl.value ?? '')
    props.notify('success', 'Copied', 'Token URL copied')
}

onMounted(() => { reload(); loadProducts() })
watch(() => props.orgUuid, () => { reload(); loadProducts() })
</script>
