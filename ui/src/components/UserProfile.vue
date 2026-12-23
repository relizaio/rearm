<template>
    <div class="home">
        <h2>User Profile</h2>
        <n-tabs type="segment" v-model:value="profileTab" size="medium" animated style="margin-bottom: 16px;" v-tabs-a11y>
        <n-tab-pane name="profile" tab="Profile">

        <div v-if="myUser" class="nameBlock mt-4">
            <n-form-item path="username" label="Your Display Name:">
                <n-input id="userName" class="w-25" v-model:value="userName" />
            </n-form-item>

            <n-icon class="clickable versionIcon reject" v-if="userName !== myUser.name"
                @click="userName = myUser.name" title="Discard Name Change" size="20"><X /></n-icon>
            <n-icon class="clickable versionIcon accept" v-if="userName !== myUser.name"
                @click="updateUserName" title="Save Name" size="20"><Check /></n-icon>
        </div>
        <div class="mt-3">
            <a href="/kauth/realms/Reliza/account" target="_blank" rel="noopener">
                <n-button type="primary">Change Authentication Details</n-button>
            </a>
        </div>
        <div class="emailsBlock">
            <h4 class="mt-4">Emails</h4>
            <n-data-table v-if="myUser && myUser.allEmails" :columns="emailFields" :data="Object.values(myUser.allEmails)">
            </n-data-table>
            <n-modal v-model:show="showProfileUpdateEmailModal" preset="dialog" :show-icon="false" style="width: 90%"
                :title="'Update email address ' + updateEmailObj.oldEmail" :hide-footer="true">
                <n-form>
                    <n-form-item label='New email:'>
                        <n-input id="profile-update-email-email" email v-model:value="updateEmailObj.newEmail" required
                            placeholder="New Email Address" />
                    </n-form-item>
                    <n-form-item label='Set as primary?'>
                        <n-checkbox :disabled="updateEmailObj.isPrimary" id="profile-update-email-primary"
                            v-model:checked="updateEmailObj.isPrimary" />
                    </n-form-item>
                    <n-form-item v-if="brandingState.marketingConsent === 'SHOWN'"
                        :label="brandingState.isDefault ? 'Receive Reliza News and Promotions?' : brandingState.marketingConsentText">
                        <n-checkbox id="profile-update-email-marketing"
                            v-model:checked="updateEmailObj.isAcceptMarketing" />
                    </n-form-item>
                    <n-button type="success" @click="updateUserEmail">Submit</n-button>
                    <n-button type="error">Reset</n-button>
                </n-form>
            </n-modal>
        </div>
        <h4>Your Organizations
            <n-icon v-if="!(myUser.installationType === 'OSS' || (myUser.installationType === 'MANAGED_SERVICE' && myUser.permissions.permissions[0].type !== 'ADMIN'))" @click="showCreateOrgModal = true" class="clickable icons"
                title="Create New Organization" style="margin-left: 8px; vertical-align: middle;" size="24"><CirclePlus /></n-icon>
        </h4>
        <ul>
            <li v-for="organization in organizations" :key="organization.uuid">
                {{ organization.name }}
                &nbsp;
                <n-icon v-if="false" @click="archiveOrganization(organization.uuid)" class="clickable icons"
                    title="Archive Organiztion" size="20"><Trash /></n-icon>
                <a v-if="false" :href="'/api/manual/v1/backup/' + organization.uuid" target="_blank"
                    rel="noopener noreferrer"><n-icon class="clickable icons"
                        title="Backup Organiztion" size="20"><ArrowDown /></n-icon></a>
            </li>
        </ul>
        <div v-if="false" class="createOrg">
            Resotre Organization
            <n-icon @click="showRestoreOrgModal = true" class="clickable icons"
                title="Restore Organiztion" size="20"><ArrowUp /></n-icon>
        </div>

        <n-modal v-model:show="showCreateOrgModal" preset="dialog" :show-icon="false" style="width: 50%"
            title="Create New Organization">
            <n-form>
                <n-form-item label="Organization Name:">
                    <n-input v-model:value="orgname" type="text" placeholder="Name of the organization" />
                </n-form-item>
                <div style="display: flex; justify-content: flex-end; gap: 8px; margin-top: 16px;">
                    <n-button @click="showCreateOrgModal = false">Cancel</n-button>
                    <n-button type="primary" @click="createOrgFromModal">Create Organization</n-button>
                </div>
            </n-form>
        </n-modal>

        <n-modal v-model:show="showRestoreOrgModal" preset="dialog" :show-icon="false" style="width: 70%"
            title="Restore Organization">
            <n-form-item label="Restore Organization" path="/api/manual/v1/restore">
                <n-upload v-model:value="restoreFile" @change="handleFileChange">
                    <n-button>Select file</n-button>
                </n-upload>
            </n-form-item>
            <n-button @click="submitFile">Restore</n-button>
        </n-modal>

        </n-tab-pane>
        <n-tab-pane name="apiKeys" tab="API Keys">
            <div class="mt-4">
                <h4>Your API Keys</h4>
                <p class="subtle">A personal key acts as you, within the permissions you set on it. Every call is also checked against your own permissions at that moment, and the lower of the two wins. A new key has no secret and no permissions until you add them.</p>
                <n-space align="end" style="margin-bottom: 12px;">
                    <n-form-item label="Organization">
                        <n-select v-model:value="newKeyOrg" :options="orgOptions" style="min-width: 280px;" />
                    </n-form-item>
                    <n-form-item label="Notes">
                        <n-input v-model:value="newKeyNotes" placeholder="What this key is for" style="min-width: 280px;" />
                    </n-form-item>
                    <n-form-item>
                        <n-button type="primary" :disabled="!newKeyOrg" @click="createMyKey">Create key</n-button>
                    </n-form-item>
                    <n-form-item v-if="!isAdminOfSelectedOrg">
                        <n-button :disabled="!newKeyOrg" @click="requestFreeformKey">Request a Free Form key</n-button>
                    </n-form-item>
                </n-space>
                <p v-if="!isAdminOfSelectedOrg" class="subtle">Need more than your own permissions allow, or a key that outlives your membership? Request a Free Form key: admins approve it with the permissions they choose, and you alone generate and see its secrets.</p>
                <ApiKeyPermissionsModal v-model:show="showRequestModal" mode="request" :api-key="null" :org-uuid="newKeyOrg || ''" :notify="notify" @saved="loadMyKeys" />
                <n-data-table :columns="myKeyFields" :data="myKeys" :scroll-x="2190" class="table-hover"></n-data-table>
                <h4 class="mt-4">CLI sessions</h4>
                <p class="subtle">Where <code>rearm login</code> signed in with one of your keys. Revoking a session signs that CLI out at once; a key created for the session is deleted with it.</p>
                <n-data-table :columns="cliSessionFields" :data="cliSessions" :scroll-x="1860" class="table-hover"></n-data-table>
                <template v-if="templatesPanel?.supported">
                    <h4 class="mt-4">Permission templates</h4>
                    <p class="subtle">Saved permission sets you can start a device-login approval or a key request from. A template grants nothing by itself: what you approve from it is reduced to your own permissions at that moment.</p>
                </template>
                <PermissionTemplatesPanel ref="templatesPanel" :org-uuid="newKeyOrg" :notify="notify" />
                <ApiKeyPermissionsModal v-model:show="showKeyEditModal" :mode="editModalMode" :api-key="selectedEditKey" :sibling-keys="myKeys" :org-uuid="selectedEditKey.org || ''" :notify="notify" @saved="loadMyKeys" />
            </div>
        </n-tab-pane>
        </n-tabs>
    </div>
</template>

<script lang="ts" setup>
// @ is an alias to /src
import { NIcon, NCheckbox, NInput, NModal, NDataTable, NForm, NFormItem, NInputGroup, NButton, NotificationType, useNotification, NUpload, NTabs, NTabPane, NSpace, NSelect } from 'naive-ui'
import { vTabsA11y } from '@/utils/tabsA11y'
import { ComputedRef, h, ref, Ref, computed, onMounted, watch } from 'vue'
import { useStore } from 'vuex'
import { useRoute, useRouter } from 'vue-router'
import { Edit as EditIcon, Eye as EyeIcon, X, Check, CirclePlus, LockOpen, Trash, ArrowDown, ArrowUp } from '@vicons/tabler'
import commonFunctions from '@/utils/commonFunctions'
import { brandingState } from '@/utils/branding'
import Swal from 'sweetalert2'
import { OnChange } from 'naive-ui/es/upload/src/interface'
import gql from 'graphql-tag'
import graphqlClient from '../utils/graphql'
import ApiKeyPermissionsModal from './ApiKeyPermissionsModal.vue'
import PermissionTemplatesPanel from './PermissionTemplatesPanel.vue'
import { createApiKeyControls, apiKeyLabelColumn } from '../utils/apiKeyControls'
import { retentionRefusal } from '../utils/packageRetention'
import { apiKeyLabel, apiKeyLabelOf } from '@/utils/apiKeyLabel'
import { hardEndCell } from '@/utils/cliSessionLifetime'


const route = useRoute()
const router = useRouter()
const store = useStore()
const notification = useNotification()
const notify = async function (type: NotificationType, title: string, content: string, duration: number = 3500) {
    notification[type]({
        content: content,
        meta: title,
        duration: 3500,
        keepAliveOnHover: true
    })
}

onMounted(async () => {
    // handle email verified
    if (route.query.emailVerified) {
        notify('success', 'Success', 'Email address verified successfully!', 8000)
    }
    await initLoad()
    await loadMyKeys()
    loadCliSessions()
})

const apiKey = ref('')
const apiKeyId = ref('')
const apiKeyHeader = ref('')
const orgname = ref('')
const emailFields: ComputedRef<any> = computed((): any => {
    const installationType = store.getters.myuser?.installationType
    const showMarketing = (installationType === 'SAAS' || installationType === 'DEMO') && brandingState.marketingConsent === 'SHOWN'
    const fields: any[] = [
        {
            key: 'email',
            title: 'Email'
        },
        {
            key: 'isPrimary',
            title: 'Primary?',
            render(row: any) {
                return h('div', row.isPrimary.toString())
            }
        },
        {
            key: 'isVerified',
            title: 'Verified?',
            render(row: any) {
                return h('div', row.isVerified.toString())
            }
        }
    ]
    if (showMarketing) {
        fields.push({
            key: 'isAcceptMarketing',
            title: brandingState.isDefault ? 'Receive Reliza Info?' : 'News and Promotions?',
            render(row: any) {
                const isMarketingAccepting = row.isAcceptMarketing ? "true" : "false";
                return h('div', isMarketingAccepting)
            }
        })
    }
    // {
    //     // <template v-slot:cell(controls)="data">
    //     //             <n-icon @click="updateEmailModal(data.item.email)" class="clickable" title="Update Email" size="20"><EditIcon /></n-icon>
    //     //         </template>
    //     key: 'controls',
    //     title: 'Manage',
    //     render(row: any) {
    //         return h('div', [
    //             h(
    //                 NIcon,
    //                 {
    //                     title: 'Update Email',
    //                     class: 'icons clickable',
    //                     size: 25,
    //                     onClick: () => updateEmailModal(row.email)
    //                 }, { default: () => h(EditIcon) }
    //             )
    //         ])
    //     }
    // }
    return fields
})
const updateEmailObj: Ref<any> = ref({})
const userName = ref('')

async function initLoad() {
    store.dispatch('fetchMyOrganizations')
    // reload my user
    const userResp = await store.dispatch('fetchMyUser')
    userName.value = userResp.name
}

function createOrg() {
    if (orgname.value) {
        store.dispatch('createOrganization', orgname.value).then(() => {
            store.dispatch('fetchMyUser')
        })
    }
    orgname.value = ''
}

const createOrgFromModal = () => {
    if (!orgname.value.trim()) {
        notify('error', 'Error', 'Please enter an organization name')
        return
    }
    store.dispatch('createOrganization', orgname.value).then(() => {
        notify('success', 'Success', 'Organization created successfully!')
        orgname.value = ''
        showCreateOrgModal.value = false
    }).catch((error: any) => {
        notify('error', 'Error', 'Failed to create organization: ' + error.message)
    })
}

const showCreateOrgModal: Ref<boolean> = ref(false)

async function archiveOrganization(orgUUID: string) {
    let orgToArchive = organizations.value.find((o: any) => o.uuid === orgUUID)
    Swal.fire({
        titleText: `Are you sure you want to archive the ${orgToArchive.name} Organization?`,
        text: `If you proceed, the organization will be archived and you will not have access to its data.`,
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, archive!',
        cancelButtonText: 'No, cancel'
    }).then(async result => {
        if (result.value) {
            let archiveOrgParams = {
                orgUuid: orgUUID
            }
            try {
                let archived = await store.dispatch('archiveOrganization', archiveOrgParams)
                if (archived) {
                    store.dispatch('fetchMyOrganizations')
                }
            } catch (err: any) {
                const retained = retentionRefusal(err)
                if (retained !== null) {
                    Swal.fire({ titleText: 'Not archived', text: retained, icon: 'warning' })
                } else {
                    Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
                }
            }
        } else if (result.dismiss === Swal.DismissReason.cancel) {
            notify('info', 'Cancelled', `Organization archiving cancelled. Your organization is still active.`)
        }
    })
}

const showRestoreOrgModal: Ref<boolean> = ref(false)
const restoreFile: Ref<File | null> = ref(null);
const handleFileChange = (data: OnChange): void => {
    restoreFile.value = data.file.file;
};

const submitFile = async () => {
    // console.log("submit file called", restoreFile.value)
    // if (restoreFile.value) {
    //     const formData = new FormData();
    //     formData.append('file', restoreFile.value);

    //     try {
    //         const response = await axios.post('/api/manual/v1/restore', formData, {
    //             headers: {
    //                 'Content-Type': 'multipart/form-data'
    //             }
    //         });
    //         showRestoreOrgModal.value = false
    //         let htmlResp = parseBackupResponse(response.data)
    //         Swal.fire({
    //             title: 'Backup Success!',
    //             customClass: {popup: 'swal-wide'},
    //             html: htmlResp,
    //             icon: 'success'
    //         })
    //     } catch (error: any) {
    //         // Handle the error
    //         showRestoreOrgModal.value = false
    //         Swal.fire(
    //             'Error',
    //             'Error Restoring ',
    //             'error'
    //         )
    //     }
    // }
};

function parseBackupResponse(jsonObject: any) {
    let htmlString = '<p>The following data was already found in the organization </p><ul>';
    console.log('data', jsonObject)
    for (const key in jsonObject) {
        if (jsonObject.hasOwnProperty(key)) {
            htmlString += '<li>' + key + ' : ';
            htmlString += jsonObject[key].length
            htmlString += '</li>';
        }
    }

    htmlString += '</ul>';
    console.log('htmlString', htmlString)
    return htmlString
}


function keyVisibleHandler(isVisible: boolean) {
    if (!isVisible) {
        // reset key
        apiKey.value = ''
        apiKeyId.value = ''
        apiKeyHeader.value = ''
    }
}
function openOrgPage(uuid: string) {
    router.push({ name: 'organization', params: { uuid: uuid } })
}
const showProfileUpdateEmailModal: Ref<boolean> = ref(false)
function updateEmailModal(email: string) {
    // locate email
    let selectedEmail = myUser.value.allEmails[email]
    updateEmailObj.value = {
        oldEmail: selectedEmail.email,
        newEmail: selectedEmail.email,
        isPrimary: selectedEmail.isPrimary,
        isAcceptMarketing: selectedEmail.isAcceptMarketing ? selectedEmail.isAcceptMarketing : false
    }
    showProfileUpdateEmailModal.value = true
}
function updateUserEmail() {
    // e.preventDefault()
    // axios.put('/api/manual/v1/user/updateEmailAddress', updateEmailObj.value).then(response => {
    //     if (response.data) {
    //         if (updateEmailObj.value.newEmail !== updateEmailObj.value.oldEmail) {
    //             notify('error', 'Error', 'Please verify your new email address for it to become active!', 5000)
    //         } else {
    //             notify('success', 'Success', 'Email address properties updated!', 5000)
    //         }
    //         // reload my user
    //         store.dispatch('fetchMyUser').then(response => {
    //             userName.value = response.name
    //         })
    //         showProfileUpdateEmailModal.value = false
    //     }
    // })
}
function updateUserName() {
    store.dispatch('updateUserName', userName.value)
}

// const myUser: Ref<any> = ref({})
const organizations: ComputedRef<any> = computed((): any => store.getters.allOrganizations)
const myUser: ComputedRef<any> = computed((): any => store.getters.myuser)

// ---- personal (USER) API keys: created here, managed here; org admins also see them in org settings ----
const profileTab = ref<'profile' | 'apiKeys'>('profile')
const myKeys: Ref<any[]> = ref([])
const myKeysLoaded = ref(false)
const newKeyOrg = ref<string | null>(null)
const newKeyNotes = ref('')
const showKeyEditModal = ref(false)
const selectedEditKey = ref<any>({})
const orgOptions = computed(() => (organizations.value || []).map((o: any) => ({ label: o.name, value: o.uuid })))
const showRequestModal = ref(false)
// TPF-113: a template saved from the request modal's picker shows in the panel once the modal closes
const templatesPanel = ref<InstanceType<typeof PermissionTemplatesPanel> | null>(null)
watch(showRequestModal, (show) => { if (!show) templatesPanel.value?.reload() })
// an org admin creates Free Form keys directly in org settings; a request would only go to themselves
const isAdminOfSelectedOrg = computed(() => {
    const perms = myUser.value?.permissions?.permissions || []
    return !!newKeyOrg.value && perms.some((p: any) => p.org === newKeyOrg.value && p.object === newKeyOrg.value && p.scope === 'ORGANIZATION' && p.type === 'ADMIN')
})
watch(orgOptions, (opts) => {
    if (newKeyOrg.value || !opts.length) return
    let stored: string | null = null
    try { stored = window.localStorage.getItem('relizaOrgUuid') } catch { stored = null }
    newKeyOrg.value = opts.find((o: any) => o.value === stored)?.value || opts[0].value
}, { immediate: true })

async function loadMyKeys () {
    try {
        const resp: any = await graphqlClient.query({
            query: gql`query myApiKeys { myApiKeys { uuid org object type keyOrder createdDate accessDate notes deniedReason declaredName status holder adminDisabled sessionMaxMinutes
                secrets { slot active createdDate lastUsedDate expiresDate }
                permissions { permissions { org scope object type meta approvals functions } } } }`,
            fetchPolicy: 'network-only'
        })
        myKeys.value = (resp.data.myApiKeys || []).map((k: any) => Object.assign({}, k, {
            orgName: store.getters.orgById(k.org)?.name || k.org,
            createdDisplay: k.createdDate ? new Date(k.createdDate).toLocaleString('en-CA') : '',
            accessDisplay: k.accessDate ? new Date(k.accessDate).toLocaleString('en-CA') : 'Never'
        }))
        myKeysLoaded.value = true
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)) }
}
const apiKeyControls = createApiKeyControls({ notify, reload: loadMyKeys, canManage: () => true, canMint: (row: any) => row.status === 'ACTIVE' || row.status === 'INACTIVE', siblings: () => myKeys.value })

async function createMyKey () {
    if (!newKeyOrg.value) return
    let created: any
    try {
        const resp: any = await graphqlClient.mutate({
            mutation: gql`mutation createUserApiKey($orgUuid: ID!, $notes: String) { createUserApiKey(orgUuid: $orgUuid, notes: $notes) { uuid } }`,
            variables: { orgUuid: newKeyOrg.value, notes: newKeyNotes.value || null }, fetchPolicy: 'no-cache'
        })
        created = resp.data.createUserApiKey
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)); return }
    newKeyNotes.value = ''
    await loadMyKeys()
    const r = await Swal.fire({ title: 'Key created', text: 'The key id exists but has no secret and no permissions yet. Generate its first secret now? Set its permissions from the Manage column; until then the key is refused everywhere.', icon: 'success', showCancelButton: true, confirmButtonText: 'Generate secret', cancelButtonText: 'Later' })
    if (r.value) await apiKeyControls.mintSecret(created.uuid, 'Secret generated')
}
function requestFreeformKey () {
    if (!newKeyOrg.value) return
    showRequestModal.value = true
}
// ---- CLI browser-login sessions ----
const cliSessions: Ref<any[]> = ref([])
async function loadCliSessions () {
    try {
        const resp: any = await graphqlClient.query({ query: gql`query myCliSessions { myCliSessions { uuid status apiKey org requestedFrom createdDate expiresDate hardExpiresDate lastUsedDate deviceInfo { reportedOs reportedTimeZone reportedClient observedIp } } }`, fetchPolicy: 'network-only' })
        cliSessions.value = (resp.data.myCliSessions || []).map((s: any) => Object.assign({}, s, {
            orgName: store.getters.orgById(s.org)?.name || s.org,
            createdDisplay: s.createdDate ? new Date(s.createdDate).toLocaleString('en-CA') : '',
            lastUsedDisplay: s.lastUsedDate ? new Date(s.lastUsedDate).toLocaleString('en-CA') : 'never',
            expiresDisplay: s.expiresDate ? new Date(s.expiresDate).toLocaleString('en-CA') : '',
            hardEndDisplay: hardEndCell(s.hardExpiresDate, (d: Date) => d.toLocaleString('en-CA'))
        }))
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)) }
}
// "Acts as" names the session's key by its label. A key missing from your keys (deleted, or a Free Form key an
// admin gave to someone else) reads as its short id; nothing is said about it while your keys have not loaded.
function actsAsLabel (s: any): string {
    return apiKeyLabelOf(s.apiKey, myKeys.value, myKeysLoaded.value ? 'not in your keys' : '')
}
async function revokeCliSession (row: any) {
    const r = await Swal.fire({ title: 'Sign this CLI out?', text: `The session${row.requestedFrom ? ' on ' + row.requestedFrom : ''} stops working at once. A key created for it is deleted.`, icon: 'warning', showCancelButton: true, confirmButtonText: 'Revoke' })
    if (!r.value) return
    try {
        await graphqlClient.mutate({ mutation: gql`mutation revokeCliSession($uuid: ID!) { revokeCliSession(uuid: $uuid) }`, variables: { uuid: row.uuid }, fetchPolicy: 'no-cache' })
        // sessions first: the revoked session's own key is deleted with it, so its row must go before the key does
        notify('success', 'Revoked', 'CLI session revoked'); await loadCliSessions(); await loadMyKeys()
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)) }
}
const cliSessionFields: ComputedRef<any> = computed((): any => [
    { key: 'requestedFrom', width: 200, title: 'CLI host (reported)' },
    { key: 'reportedOs', width: 150, title: 'System', render: (row: any) => h('span', { class: row.deviceInfo?.reportedOs ? '' : 'text-muted' }, row.deviceInfo?.reportedOs || 'unknown') },
    { key: 'reportedTimeZone', width: 130, title: 'Time zone', render: (row: any) => h('span', { class: row.deviceInfo?.reportedTimeZone ? '' : 'text-muted' }, row.deviceInfo?.reportedTimeZone || 'unknown') },
    { key: 'observedIp', width: 150, title: 'Address seen by server', render: (row: any) => h('code', { style: 'font-size: 12px;' }, row.deviceInfo?.observedIp || 'unknown') },
    { key: 'keyLabel', width: 260, title: 'Acts as', render: (row: any) => actsAsLabel(row) },
    { key: 'orgName', width: 200, title: 'Organization' },
    { key: 'createdDisplay', width: 170, title: 'Signed in' },
    { key: 'lastUsedDisplay', width: 170, title: 'Last used' },
    { key: 'expiresDisplay', width: 170, title: 'Expires' },
    { key: 'hardEndDisplay', width: 170, title: 'Ends (key limit)' },
    { key: 'controls', title: 'Manage', render: (row: any) => h(NButton, { size: 'tiny', type: 'error', onClick: () => revokeCliSession(row) }, { default: () => 'Revoke' }) }
])
const editModalMode = ref<'edit' | 'view'>('edit')
function editMyKey (row: any, mode: 'edit' | 'view' = 'edit') {
    editModalMode.value = mode
    selectedEditKey.value = commonFunctions.deepCopy(row)
    showKeyEditModal.value = true
}
const myKeyFields: ComputedRef<any> = computed((): any => [
    { key: 'kind', width: 150, title: 'Type', render: (row: any) => row.type === 'USER' ? 'Personal' : 'Free Form (held)' },
    apiKeyLabelColumn(() => myKeys.value),
    { key: 'orgName', width: 200, title: 'Organization' },
    { key: 'createdDisplay', width: 170, title: 'Created' },
    { key: 'accessDisplay', width: 170, title: 'Last Accessed' },
    { key: 'status', width: 170, title: 'Status', render: apiKeyControls.statusCell },
    { key: 'secrets', width: 280, title: 'Secrets', render: apiKeyControls.secretsCell },
    {
        key: 'ceiling', width: 160, title: 'Permissions',
        render: (row: any) => {
            const n = (row.permissions?.permissions || []).length
            return h('span', { class: n ? '' : 'text-muted' }, n ? `${n} permission${n === 1 ? '' : 's'}` : 'none (key is inert)')
        }
    },
    { key: 'notes', width: 180, title: 'Notes' },
    {
        key: 'controls', title: 'Manage',
        render: (row: any) => {
            const els: any[] = []
            // personal keys: the owner shapes the ceiling; held Free Form keys: only while the request is pending
            if (row.type === 'USER' || row.status === 'REQUESTED') {
                els.push(h(NIcon, { title: row.type === 'USER' ? 'Set Permissions For Key' : 'Propose Permissions', class: 'icons clickable', size: 25, onClick: () => editMyKey(row) }, { default: () => h(EditIcon) }))
            } else {
                // a held Free Form key: the admins own its permissions, the holder can see them
                els.push(h(NIcon, { title: 'View Permissions', class: 'icons clickable', size: 25, onClick: () => editMyKey(row, 'view') }, { default: () => h(EyeIcon) }))
            }
            els.push(h(NIcon, { title: 'Delete Key', class: 'icons clickable', size: 25, onClick: () => apiKeyControls.deleteApiKey(row, (row.status === 'REQUESTED' || row.status === 'DENIED' ? 'the request ' : 'the key ') + apiKeyLabel(row, { withType: true, siblings: myKeys.value })) }, { default: () => h(Trash) }))
            return h('div', els)
        }
    }
])
</script>

<style lang="scss">
.organization {
    width: 350px;
    height: 50px;
    border-style: solid;
    border-width: 1px;
}

.nameBlock {
    padding-top: 15px;
}

.inline {
    display: inline;
}

.nameBlock {
    padding-bottom: 15px;

    label {
        display: block;
        font-weight: bold;
    }

    input {
        display: inline-block;
        width: 85%;
    }

    .accept {
        color: green;
    }

    .accept:hover {
        color: darkgreen;
    }

    .reject {
        color: red;
    }

    .reject:hover {
        color: darkred;
    }
}
</style>
