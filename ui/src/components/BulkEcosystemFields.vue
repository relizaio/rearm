<template>
    <!-- The ecosystem (and namespace) of a selector form (FDAW-171 3.3): a labelled select offering the purl
         types present, which also takes a typed value; an absent value says so instead of "Matches 0". -->
    <div v-if="selector" data-testid="bulk-ecosystem-fields">
        <n-form-item :label="ECOSYSTEM_LABEL" show-require-mark :feedback="ECOSYSTEM_HELP">
            <n-select :value="choice.type || null" :options="typeOptions" filterable tag clearable
                :disabled="disabled" :placeholder="ECOSYSTEM_PLACEHOLDER" :on-create="createOption"
                data-testid="bulk-ecosystem" @update:value="setType" />
        </n-form-item>
        <n-form-item v-if="choice.form === 'NAMESPACE'" :label="NAMESPACE_LABEL" show-require-mark
            :feedback="NAMESPACE_HELP">
            <n-select :value="choice.namespace || null" :options="nsOptions" filterable tag clearable
                :disabled="disabled" :placeholder="NAMESPACE_PLACEHOLDER" :on-create="createNamespace"
                data-testid="bulk-namespace" @update:value="setNamespace" />
        </n-form-item>
        <n-alert v-if="unknownText" type="info" :show-icon="false" style="margin-bottom: 12px; font-size: 12px;"
            data-testid="bulk-ecosystem-unknown">{{ unknownText }}</n-alert>
    </div>
</template>

<script lang="ts" setup>
import { computed } from 'vue'
import { NAlert, NFormItem, NSelect } from 'naive-ui'
import { isSelectorForm } from '@/utils/bulkSelectorForm'
import type { BulkSelectorChoice } from '@/utils/bulkSelectorForm'
import { ecosystemOptions, namespaceOptions, normalizeEcosystem, unknownEcosystemText } from '@/utils/bulkNeeds'
import type { EcosystemOption, NeedsRow } from '@/utils/bulkNeeds'
import { ECOSYSTEM_HELP, ECOSYSTEM_LABEL, ECOSYSTEM_PLACEHOLDER, NAMESPACE_HELP, NAMESPACE_LABEL,
    NAMESPACE_PLACEHOLDER } from '@/utils/bulkTextKinds'

// choice is the parent's reactive selector, written in place, as the bare inputs did before.
const props = defineProps<{
    choice: BulkSelectorChoice
    rows: NeedsRow[] | null
    where: 'release' | 'releaseSbom'
    disabled?: boolean
}>()

const selector = computed(() => isSelectorForm(props.choice))
const typeOptions = computed((): EcosystemOption[] => (props.rows ? ecosystemOptions(props.rows) : []))
const nsOptions = computed((): EcosystemOption[] =>
    (props.rows && props.choice.type ? namespaceOptions(props.rows, props.choice.type) : []))
// While the rows load (or above the cap) nothing is known, so nothing is called unknown.
const unknownText = computed((): string | null => (props.rows
    ? unknownEcosystemText(props.choice, typeOptions.value, props.where, nsOptions.value) : null))

function createOption (label: string): EcosystemOption {
    const v = normalizeEcosystem(label)
    return { label: v, value: v }
}
function createNamespace (label: string): EcosystemOption {
    const v = (label ?? '').trim()
    return { label: v, value: v }
}
function setType (v: string | null) {
    // eslint-disable-next-line vue/no-mutating-props
    props.choice.type = normalizeEcosystem(v ?? '')
}
function setNamespace (v: string | null) {
    // eslint-disable-next-line vue/no-mutating-props
    props.choice.namespace = (v ?? '').trim()
}
</script>
