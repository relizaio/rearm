<template>
    <n-collapse v-model:expanded-names="expandedNames" data-testid="safety-class-collapse">
        <n-collapse-item name="classes" :title="PANE_TITLE">
            <div data-testid="safety-class-help" style="margin-bottom: 8px;">{{ PANE_HELP }}</div>
            <div v-if="loadError" data-testid="safety-class-load-error" style="word-break: break-word;">{{ loadError }}</div>
            <div v-if="!current.length" data-testid="safety-class-empty">{{ PANE_EMPTY }}</div>
            <n-data-table v-else :columns="columns" :data="current" :row-key="rowKey" size="small"
                data-testid="safety-class-current" />
            <template v-if="history.length > current.length">
                <n-checkbox v-model:checked="showHistory" style="margin-top: 8px;" data-testid="safety-class-history-toggle">
                    {{ HISTORY_TOGGLE }}
                </n-checkbox>
                <n-data-table v-if="showHistory" :columns="columns" :data="history" :row-key="rowKey" size="small"
                    style="margin-top: 8px;" data-testid="safety-class-history" />
            </template>
            <n-form v-if="canDeclare" label-placement="top" style="margin-top: 16px;" data-testid="safety-class-form">
                <n-form-item label="Scheme">
                    <n-select v-model:value="scheme" :options="SCHEME_OPTIONS" clearable data-testid="safety-class-scheme"
                        @update:value="onSchemeChange" />
                </n-form-item>
                <n-form-item label="Level">
                    <n-select v-model:value="level" :options="levelSelectOptions" clearable data-testid="safety-class-level" />
                </n-form-item>
                <n-form-item label="Reason">
                    <n-input v-model:value="reason" type="textarea" :maxlength="2048" data-testid="safety-class-reason" />
                </n-form-item>
                <n-form-item label="Risk file reference (optional)">
                    <n-input v-model:value="reference" :maxlength="512" data-testid="safety-class-reference" />
                </n-form-item>
                <div v-if="declareError" data-testid="safety-class-error" style="color: #d03050; margin-bottom: 8px; word-break: break-word;">
                    {{ declareError }}
                </div>
                <n-button type="primary" :disabled="!canSubmit" :loading="saving" data-testid="safety-class-declare"
                    @click="declare">{{ DECLARE_BUTTON }}</n-button>
            </n-form>
        </n-collapse-item>
    </n-collapse>
</template>

<script lang="ts">
export default {
    name: 'ComponentSafetyClassPane'
}
</script>
<script lang="ts" setup>
import { computed, onMounted, ref, watch } from 'vue'
import { NButton, NCheckbox, NCollapse, NCollapseItem, NDataTable, NForm, NFormItem, NInput, NSelect, useNotification } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { DECLARE_COMPONENT_SAFETY_CLASS } from '@/graphql/componentSafetyClass'
import {
    DECLARE_BUTTON, DECLARED_NOTICE, HISTORY_TOGGLE, PANE_EMPTY, PANE_HELP, PANE_TITLE, SCHEME_OPTIONS, UNKNOWN_USER,
    dateOf, defaultScheme, levelOptions, loadComponentSafetyClasses
} from '@/utils/componentSafetyClass'

const props = defineProps<{ componentUuid: string, deviceClass: string }>()

const notification = useNotification()

const current = ref<any[]>([])
const history = ref<any[]>([])
const canDeclare = ref(false)
const expandedNames = ref<string[]>([])
const showHistory = ref(false)
const loadError = ref<string | null>(null)

const scheme = ref<string | null>(defaultScheme(props.deviceClass))
const level = ref<string | null>(null)
const reason = ref('')
const reference = ref('')
const saving = ref(false)
const declareError = ref<string | null>(null)

const levelSelectOptions = computed(() => levelOptions(scheme.value).map(l => ({ label: l, value: l })))
const canSubmit = computed(() => !saving.value && !!scheme.value && !!level.value && reason.value.trim() !== '')

const columns = [
    { title: 'Scheme', key: 'scheme' },
    { title: 'Level', key: 'level' },
    { title: 'Declared by', key: 'declaredByName', render: (r: any) => r.declaredByName || UNKNOWN_USER },
    { title: 'Declared at', key: 'declaredAt', render: (r: any) => dateOf(r.declaredAt) },
    { title: 'Reason', key: 'reason', render: (r: any) => r.reason ?? '' },
    { title: 'Risk file reference', key: 'riskFileReference', render: (r: any) => r.riskFileReference ?? '' }
]

function rowKey (r: any): string {
    return `${r.scheme}|${r.declaredAt}|${r.level}`
}

function onSchemeChange () {
    level.value = null
}

function apply (data: any) {
    current.value = data?.current ?? []
    history.value = data?.history ?? []
    canDeclare.value = data?.canDeclare === true
    expandedNames.value = current.value.length ? ['classes'] : []
}

async function load () {
    if (!props.componentUuid) return
    try {
        const r = await loadComponentSafetyClasses(graphqlClient as any, props.componentUuid)
        loadError.value = null
        apply(r.data)
    } catch (err: any) {
        loadError.value = graphqlRefusalText(err)
        apply(null)
    }
}

async function declare () {
    if (!canSubmit.value) return
    saving.value = true
    declareError.value = null
    const riskRef = reference.value.trim() === '' ? null : reference.value
    try {
        await graphqlClient.mutate({
            mutation: DECLARE_COMPONENT_SAFETY_CLASS,
            variables: {
                component: props.componentUuid,
                declaration: { scheme: scheme.value, level: level.value, reason: reason.value, riskFileReference: riskRef }
            }
        })
        notification.success({ title: DECLARED_NOTICE, duration: 3500 })
        level.value = null
        reason.value = ''
        reference.value = ''
        await load()
    } catch (err: any) {
        declareError.value = graphqlRefusalText(err)
    } finally {
        saving.value = false
    }
}

onMounted(load)
watch(() => props.componentUuid, load)
</script>
