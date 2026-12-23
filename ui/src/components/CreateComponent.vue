<template>
    <div class="createComponentGlobal">
        <div v-if="!props.isHideTitle">Create {{ componentProductWords.componentFirstUpper }}</div>
        <n-tabs v-if="!isProduct" type="segment" animated v-tabs-a11y>
            <n-tab-pane name="create" :tab="'Create ' + componentProductWords.componentFirstUpper">
        <n-form
            ref="createComponentForm"
            :model="component"
            :rules="rules">
            <n-form-item    path="name"
                            label="Name">
                <n-input
                            v-model:value="component.name"
                            required
                            :placeholder="'Enter ' + componentProductWords.component + ' name'" />
            </n-form-item>
            <n-form-item    path="defaultBranch"
                            v-if="!isProduct"
                            :label="'Default ' + componentProductWords.branch">
                <n-select
                            v-model:value="component.defaultBranch"
                            :placeholder="'Enter ' + componentProductWords.component + ' default branch'"
                            :options="defaultBranchNames" />
            </n-form-item>
            <n-form-item    path="versionSchema"
                            label="Version Schema">
                <n-select
                            v-model:value="component.versionSchema"
                            tag
                            filterable
                            :placeholder="'Enter ' + componentProductWords.component + ' version schema'"
                            :options="constants.VersionTypes" />
                <n-input
                            v-if="component.versionSchema === 'custom_version'"
                            v-model:value="customVersionSchema"
                            placeholder="Custom Version Schema" />
            </n-form-item>
            <n-form-item    v-if="myUser.installationType !== 'OSS'"
                            path="marketingversionSchema"
                            label="Marketing Version Schema">
                <n-switch v-model:value="marketingVersionEnabled"  @update:value="toggleMarketingVersion"/>
                <n-select
                            v-if="marketingVersionEnabled"
                            v-model:value="component.marketingVersionSchema"
                            :placeholder="'Enter ' + componentProductWords.component + ' marketing version schema'"
                            :options="constants.VersionTypes" />
                <n-input
                            v-if="component.marketingVersionSchema === 'custom_version' && marketingVersionEnabled"
                            v-model:value="customMarketingVersion"
                            placeholder="Custom Version Schema" />
            </n-form-item>
            <n-form-item    path="featureBranchVersioning"
                            v-if="!isProduct"
                            label="Feature Branch Version Schema">
                <n-select
                            v-model:value="component.featureBranchVersioning"
                            placeholder="Enter version schema for feature branches"
                            :options="featureBranchVersionTypes" />
                <n-input
                            v-if="component.featureBranchVersioning === 'custom_version'"
                            v-model:value="customFeatureBranchVersioning"
                            placeholder="Custom Feature Branch Version Schema" />
            </n-form-item>
            <n-form-item    path="kind"
                            label="Kind">
                <n-select
                            v-model:value="componentKind"
                            data-testid="component-kind-select"
                            :options="CREATE_KIND_OPTIONS" />
                <template #feedback>
                    {{ CREATE_KIND_HELP }}
                </template>
            </n-form-item>
            <n-form-item    path="identifiers"
                            label="Identifiers">
                <n-dynamic-input v-model:value="component.identifiers" :on-create="onCreateIdentifier">
                    <template #create-button-default>
                        Add Identifier
                    </template>
                    <template #default="{ value }">
                        <n-select style="width: 200px;" v-model:value="value.idType"
                            :options="constants.IdentifierTypes"
                            @update:value="() => { value.idValue = '' }" />
                        <n-select v-if="value.idType === 'SPECIFICATION'" style="width: 260px;"
                            v-model:value="value.idValue"
                            :options="constants.SpecificationTypes"
                            placeholder="Choose the document this component carries" />
                        <compliance-document-select v-else-if="value.idType === 'COMPLIANCE_DOCUMENT'" v-model:value="value.idValue" />
                        <n-input v-else type="text" v-model:value="value.idValue" placeholder="Enter identifier value" />
                    </template>
                </n-dynamic-input>
            </n-form-item>
            <!-- Distribution module: device classification -->
            <n-form-item v-if="myUser.installationType !== 'OSS'" label="Nature">
                <n-select v-model:value="component.nature"
                    :options="[{label: 'Software', value: 'SOFTWARE'}, {label: 'Hardware', value: 'HARDWARE'}]" />
            </n-form-item>
            <n-form-item v-if="myUser.installationType !== 'OSS'" label="Device class">
                <n-select v-model:value="component.deviceClass"
                    :options="[{label: 'Not a medical device', value: 'NONE'}, {label: 'Medical (untracked)', value: 'MEDICAL_UNTRACKED'}, {label: 'Medical (tracked / 821)', value: 'MEDICAL_TRACKED'}]" />
                <template v-if="!isProduct" #feedback>
                    <span data-testid="create-component-device-hint">{{ COMPONENT_DEVICE_HINT }}</span>
                </template>
            </n-form-item>
            <template v-if="myUser.installationType !== 'OSS' && component.deviceClass !== 'NONE'">
                <n-form-item label="Issuing agency">
                    <n-select v-model:value="component.medicalProfile.issuingAgency" clearable :options="ISSUING_AGENCY_OPTIONS" />
                    <template #feedback>
                        <span data-testid="create-issuing-agency-help">{{ ISSUING_AGENCY_HELP }}</span>
                    </template>
                </n-form-item>
                <n-form-item label="UDI-bearing component">
                    <n-switch v-model:value="component.medicalProfile.udiBearing" />
                    <template #feedback>
                        <span data-testid="create-udi-bearing-help">{{ DEVICE_FIELD_HELP.udiBearing.text }} <a data-testid="create-udi-bearing-help-link"
                            :href="DEVICE_FIELD_HELP.udiBearing.link.url" target="_blank" rel="noopener noreferrer">{{ DEVICE_FIELD_HELP.udiBearing.link.text }}</a></span>
                    </template>
                </n-form-item>
            </template>
            <n-form-item v-if="myUser.installationType !== 'OSS' && component.deviceClass !== 'NONE'" label="Device identifiers (UDI)">
                <n-dynamic-input v-model:value="udiIdentifiers" :on-create="onCreateUdiIdentifier">
                    <template #create-button-default>Add UDI identifier</template>
                    <template #default="{ value }">
                        <n-select style="width: 160px;" v-model:value="value.idType"
                            :options="[{label: 'UDI', value: 'UDI'}, {label: 'UDI-DI', value: 'UDI_DI'}, {label: 'UDI-PI', value: 'UDI_PI'}]" />
                        <n-input type="text" v-model:value="value.idValue" placeholder="Enter identifier value" />
                    </template>
                </n-dynamic-input>
            </n-form-item>
            <n-form-item    path="vcs"
                            v-if="!isProduct"
                            label="Select VCS Repo">
                <n-select
                            v-on:update:value="value => {resolveCreateRepoStatus(value)}"
                            v-model:value="component.vcs"
                            :options="vcsRepos" />
            </n-form-item>
            <n-form-item 
                v-if="!isProduct && component.vcs && component.vcs !== 'add_new_repo'"
                path="repoPath" 
                label="Repository Path">
                <n-input
                    v-model:value="component.repoPath"
                    placeholder="e.g., services/auth, frontend/web" />
                <template #feedback>
                    Optional: Path within repository for monorepo components
                </template>
            </n-form-item>
            <n-form-item v-if="!isProduct && isCreateNewRepo"
                        label="Create New VCS Repository">
                <create-vcs-repository
                                        v-if="isCreateNewRepo"
                                        @createdVcsRepo="createdVcsRepo"
                                        :orguuid="props.orgProp" />
            </n-form-item>
            <div v-if="!isCreateNewRepo">
                <n-button type="success" @click="onSubmit">Submit</n-button>
                <n-button type="warning" @click="onReset">Reset</n-button>
            </div>
        </n-form>
            </n-tab-pane>
            <n-tab-pane name="import" tab="Import CycloneDX">
                <n-form-item label="CycloneDX JSON">
                    <n-input
                        v-model:value="cdxJson"
                        type="textarea"
                        :rows="12"
                        placeholder="Paste CycloneDX JSON here..." />
                </n-form-item>
                <n-button type="success" :loading="importingCdx" @click="importCyclonedx">Import</n-button>
                <n-button type="warning" style="margin-left: 8px;" @click="cdxJson = ''">Reset</n-button>
            </n-tab-pane>
        </n-tabs>
        <n-form
            v-if="isProduct"
            ref="createComponentForm"
            :model="component"
            :rules="rules">
            <n-form-item    path="name"
                            label="Name">
                <n-input
                            v-model:value="component.name"
                            required
                            :placeholder="'Enter ' + componentProductWords.component + ' name'" />
            </n-form-item>
            <n-form-item    path="versionSchema"
                            label="Version Schema">
                <n-select
                            v-model:value="component.versionSchema"
                            tag
                            filterable
                            :placeholder="'Enter ' + componentProductWords.component + ' version schema'"
                            :options="constants.VersionTypes" />
                <n-input
                            v-if="component.versionSchema === 'custom_version'"
                            v-model:value="customVersionSchema"
                            placeholder="Custom Version Schema" />
            </n-form-item>
            <n-form-item    v-if="myUser.installationType !== 'OSS'"
                            path="marketingversionSchema"
                            label="Marketing Version Schema">
                <n-switch v-model:value="marketingVersionEnabled"  @update:value="toggleMarketingVersion"/>
                <n-select
                            v-if="marketingVersionEnabled"
                            v-model:value="component.marketingVersionSchema"
                            :placeholder="'Enter ' + componentProductWords.component + ' marketing version schema'"
                            :options="constants.VersionTypes" />
                <n-input
                            v-if="component.marketingVersionSchema === 'custom_version' && marketingVersionEnabled"
                            v-model:value="customMarketingVersion"
                            placeholder="Custom Version Schema" />
            </n-form-item>
            <n-form-item    path="kind"
                            label="Kind">
                <n-select
                            v-model:value="componentKind"
                            data-testid="component-kind-select"
                            :options="CREATE_KIND_OPTIONS" />
                <template #feedback>
                    {{ CREATE_KIND_HELP }}
                </template>
            </n-form-item>
            <n-form-item    path="identifiers"
                            label="Identifiers">
                <n-dynamic-input v-model:value="component.identifiers" :on-create="onCreateIdentifier">
                    <template #create-button-default>
                        Add Identifier
                    </template>
                    <template #default="{ value }">
                        <n-select style="width: 200px;" v-model:value="value.idType"
                            :options="constants.IdentifierTypes"
                            @update:value="() => { value.idValue = '' }" />
                        <n-select v-if="value.idType === 'SPECIFICATION'" style="width: 260px;"
                            v-model:value="value.idValue"
                            :options="constants.SpecificationTypes"
                            placeholder="Choose the document this component carries" />
                        <compliance-document-select v-else-if="value.idType === 'COMPLIANCE_DOCUMENT'" v-model:value="value.idValue" />
                        <n-input v-else type="text" v-model:value="value.idValue" placeholder="Enter identifier value" />
                    </template>
                </n-dynamic-input>
            </n-form-item>
            <div>
                <n-button type="success" @click="onSubmit">Submit</n-button>
                <n-button type="warning" @click="onReset">Reset</n-button>
            </div>
        </n-form>
    </div>
</template>

<script lang="ts">
export default {
    name: 'CreateComponent'
}
</script>
<script lang="ts" setup>
import { Ref, ref, ComputedRef, computed } from 'vue'
import { useStore } from 'vuex'
import { FormInst, NForm, NFormItem, NInput, NButton, NSelect, NSwitch, NDynamicInput, NTabs, NTabPane } from 'naive-ui'
import { vTabsA11y } from '@/utils/tabsA11y'
import { useNotification } from 'naive-ui'
import ComplianceDocumentSelect from '@/components/ComplianceDocumentSelect.vue'
import gql from 'graphql-tag'
import graphqlClient from '@/utils/graphql'
import CreateVcsRepository from '@/components/CreateVcsRepository.vue'
import constants from '@/utils/constants'
import commonFunctions from '@/utils/commonFunctions'
import { CREATE_KIND_HELP, CREATE_KIND_OPTIONS, DEFAULT_CREATE_KIND, ComponentKindName, withCreateKind } from '@/utils/componentKinds'
import { COMPONENT_DEVICE_HINT, DEVICE_FIELD_HELP, ISSUING_AGENCY_HELP, ISSUING_AGENCY_OPTIONS } from '@/utils/medicalDeviceSetup'

const props = defineProps<{
    orgProp: string,
    isProduct: Boolean,
    isHideTitle: Boolean
}>()
const emit = defineEmits(['componentCreated'])

const store = useStore()
const notification = useNotification()

const notify = (type: 'success' | 'error' | 'warning' | 'info', title: string, content: string) => {
    notification[type]({ title, content, duration: 5000 })
}

const createComponentForm = ref<FormInst | null>(null)

const customFeatureBranchVersioning = ref('')
const customMarketingVersion = ref('')
const customVersionSchema = ref('')

const defaultBranchNames = [
    { label: 'main', value: 'main' },
    { label: 'master', value: 'master' }
]

const isCreateNewRepo:ComputedRef<boolean> = computed((): any => {
    return (!isCreatedNewRepo.value && component.value.vcs === 'add_new_repo')
})

const isCreatedNewRepo = ref(false)

const myUser = store.getters.myuser
const myorg: ComputedRef<any> = computed((): any => store.getters.myorg)

const featureBranchVersionTypes = constants.BranchVersionTypes

const marketingVersionEnabled = ref(false)

// Kept beside the form object: the input carries a kind only when DOCUMENT is chosen (withCreateKind).
const componentKind = ref<ComponentKindName>(DEFAULT_CREATE_KIND)


const toggleMarketingVersion = async function(value: boolean){
    if(value){
        marketingVersionEnabled.value = true
        component.value.versionType = 'MARKETING'
    }
    else{
        component.value.versionType = 'DEV'
        marketingVersionEnabled.value = false
    }
        
}

const onSubmit = async function () {
    createComponentForm.value?.validate((errors) => {
        if (!errors) {
            onSubmitSuccess()
        }
    })
}

const onSubmitSuccess = async function () {
    if (component.value.versionSchema === 'custom_version') {
        component.value.versionSchema = customVersionSchema.value
    }
    if (component.value.marketingVersionSchema === 'custom_version') {
        component.value.marketingVersionSchema = customMarketingVersion.value
    }
    if (component.value.featureBranchVersioning === 'custom_version') {
        component.value.featureBranchVersioning = customFeatureBranchVersioning.value
    }
    // Distribution module: only send profiles relevant to the chosen axes.
    if (component.value.deviceClass === 'NONE') component.value.medicalProfile = null
    // UDI entries live in the same unified identifiers list as PURL/TEI/CPE.
    const mergedIds = [...(component.value.identifiers || []), ...(udiIdentifiers.value || [])]
        .filter((i: any) => i.idType && i.idValue)
    component.value.identifiers = mergedIds
    const storeResp = await store.dispatch('createComponent', withCreateKind(component.value, componentKind.value))
    emit('componentCreated', storeResp.uuid)
    onReset()
}

const onReset = function () {
    component.value = {
        defaultBranch: 'main',
        featureBranchVersioning: '',
        name: '',
        org: props.orgProp,
        type: props.isProduct ? 'PRODUCT' : 'COMPONENT',
        vcs: '',
        repoPath: '',
        versionSchema: '',
        versionType: 'DEV',
        marketingVersionSchema: '',
        identifiers: []
    }
    udiIdentifiers.value = []
    componentKind.value = DEFAULT_CREATE_KIND
}

const component = ref<any>({
    defaultBranch: 'main',
    featureBranchVersioning: '',
    name: '',
    org: props.orgProp ? props.orgProp : '',
    type: props.isProduct ? 'PRODUCT' : 'COMPONENT',
    vcs: '',
    repoPath: '',
    versionSchema: '',
    versionType: 'DEV',
    marketingVersionSchema: '',
    identifiers: [],
    // Distribution module — device classification.
    nature: 'SOFTWARE',
    deviceClass: 'NONE',
    medicalProfile: { issuingAgency: null, udiBearing: false }
})

// Device-gated UDI entries, merged into component.identifiers on submit.
const udiIdentifiers = ref<any[]>([])

const orgTerminology = myorg.value?.terminology
const resolvedWords = commonFunctions.resolveWords(!props.isProduct, orgTerminology)
const componentProductWords = {
    componentFirstUpper: resolvedWords.componentFirstUpper,
    component: resolvedWords.component,
    componentsFirstUpper: resolvedWords.componentsFirstUpper,
    branch: resolvedWords.branchFirstUpper
}

const resolveCreateRepoStatus = function (repoId: string) {
    isCreatedNewRepo.value = !(repoId === 'add_new_repo')
}

const rules = {
    name: {
        required: true,
        message: 'Name is required',
        trigger: ['blur', 'input'],
        validator: (rule: any, value: string) => {
            if (!value || value.trim() === '') {
                return new Error('Component name cannot be empty')
            }
            return true
        }
    },
    defaultBranch: {
        required: true,
        message: 'Default branch is required'
    },
    org: {
        required: true,
        message: 'Organization is required'
    },
    versionSchema: {
        required: true,
        message: 'Version schema is required'
    },
    featureBranchVersioning: {
        required: true,
        message: 'Feature branch version schema is required'
    }
}

const vcsRepos: ComputedRef<any> = computed((): any => {
    const storeVcs = store.getters.vcsReposByOrg(props.orgProp)
    const retMap = storeVcs.map((repo: any) => {
        const repoObj = {
            label: repo.name,
            value: repo.uuid
        }
        return repoObj
    })
    retMap.push({
        label: 'Add new repository',
        value: 'add_new_repo'
    })
    return retMap
})

const createdVcsRepo = async function (repoValue: string) {
    isCreatedNewRepo.value = true
    await store.dispatch('fetchVcsRepos', { org: props.orgProp, forceRefresh: true })
    component.value.vcs = repoValue
}

function onCreateIdentifier () {
    return {
        idType: '',
        idValue: ''
    }
}

function onCreateUdiIdentifier () {
    return {
        idType: 'UDI_DI',
        idValue: ''
    }
}

store.dispatch('fetchVcsRepos', props.orgProp)

const cdxJson = ref('')
const importingCdx = ref(false)

async function importCyclonedx() {
    if (!cdxJson.value.trim()) {
        notify('warning', 'Empty Input', 'Please paste a CycloneDX JSON before importing.')
        return
    }
    importingCdx.value = true
    try {
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation importCyclonedxComponents($orgUuid: ID!, $cdxJson: String!) {
                    importCyclonedxComponents(orgUuid: $orgUuid, cdxJson: $cdxJson) {
                        componentName
                        version
                        success
                        error
                    }
                }`,
            variables: {
                orgUuid: props.orgProp,
                cdxJson: cdxJson.value
            }
        })
        const results: any[] = (response.data as any)?.importCyclonedxComponents || []
        const errors = results.filter((r: any) => !r.success)
        const successes = results.filter((r: any) => r.success)
        if (errors.length) {
            for (const e of errors) {
                notify('error', `Import failed: ${e.componentName || 'unknown'}`, e.error || 'Unknown error')
            }
        }
        if (successes.length) {
            notify('success', 'Import Complete', `Successfully imported ${successes.length} component(s).`)
            cdxJson.value = ''
            await store.dispatch('fetchComponents', { orgid: props.orgProp, forceRefresh: true })
            emit('componentCreated', null)
        }
    } catch (err: any) {
        notify('error', 'Import Error', commonFunctions.parseGraphQLError(err.message))
    } finally {
        importingCdx.value = false
    }
}

</script>

<style scoped lang="scss">
.createComponentGlobal {
    margin-left: 20px;
}
</style>