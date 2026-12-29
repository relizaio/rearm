<template>
    <div class="featureSetParticipation">
        <h3>{{ heading }}</h3>
        <n-spin v-if="state === LoadState.LOADING" />
        <p v-else-if="state === LoadState.ERROR" class="muted" data-testid="participation-error">{{ PARTICIPATION_LOAD_ERROR }}</p>
        <template v-else>
            <n-data-table
                v-if="rows.length > 0"
                :columns="columns"
                :data="rows"
                :pagination="{ pageSize: 20 }"
                :row-key="(row: ParticipationRow) => row.key"
            />
            <n-empty v-else :description="NO_FEATURE_SETS" />
            <n-collapse class="whyNot" :expanded-names="whyNotExpanded" @update:expanded-names="onWhyNotExpanded">
                <n-collapse-item :title="WHY_NOT_TITLE" :name="WHY_NOT_NAME">
                    <p data-testid="why-not-rule">{{ WHY_NOT_RULE }}</p>
                    <p data-testid="why-not-auto-integrate-rule">{{ WHY_NOT_AUTO_INTEGRATE_RULE }}</p>
                    <p v-if="isBranch" data-testid="why-not-branch-rule">{{ WHY_NOT_BRANCH_RULE }}</p>
                    <p v-if="rows.length === 0" data-testid="no-match">{{ noMatchText(props.mode) }}</p>
                    <div data-testid="why-not-properties">
                        <p v-if="propertiesBlock.kind === WhyNotPropertiesKind.LOAD_ERROR" class="muted">{{ PROPERTIES_LOAD_ERROR }}</p>
                        <p v-else-if="propertiesBlock.kind === WhyNotPropertiesKind.HIDDEN" class="muted">{{ PROPERTIES_HIDDEN }}</p>
                        <p v-else-if="propertiesBlock.kind === WhyNotPropertiesKind.NO_VCS" class="muted">{{ NO_VCS }}</p>
                        <p v-else-if="propertiesBlock.kind === WhyNotPropertiesKind.NO_PROPERTIES" class="muted">{{ NO_PROPERTIES }}</p>
                        <repository-properties-table v-else :properties="propertiesBlock.rows" :can-clear="false" />
                    </div>
                </n-collapse-item>
            </n-collapse>
        </template>
    </div>
</template>

<script lang="ts">
export default {
    name: 'FeatureSetParticipation'
}
</script>

<script lang="ts" setup>
import { ref, h, computed, onMounted, watch, VNodeChild } from 'vue'
import { NDataTable, NSpin, NEmpty, NTag, NCollapse, NCollapseItem, DataTableColumns } from 'naive-ui'
import { RouterLink } from 'vue-router'
import graphqlClient from '../utils/graphql'
import graphqlQueries from '../utils/graphqlQueries'
import { PARTICIPATION_EXCLUDED_TAG } from '../utils/autoIntegrateInclusion'
import { sourceLabel } from '../utils/propertyPatterns'
import RepositoryPropertiesTable from './RepositoryPropertiesTable.vue'
import {
    INCLUDED_BY_MANUAL, INCLUDED_BY_NAME_PATTERN, INCLUDED_BY_PATTERN, INCLUDED_BY_PROPERTY_PATTERN, INCLUDED_BY_TITLE,
    IncludedByKind, MATCHED_HIDDEN_TEXT, MatchedByKind, NONE_PLACEHOLDER, NO_FEATURE_SETS, NO_PROPERTIES, NO_VCS,
    PARTICIPATION_LOAD_ERROR, PROPERTIES_HIDDEN, PROPERTIES_LOAD_ERROR, ParticipationMode, ParticipationRow,
    PropertiesResult, WHY_NOT_AUTO_INTEGRATE_RULE, WHY_NOT_BRANCH_RULE, WHY_NOT_NAME, WHY_NOT_RULE, WHY_NOT_TITLE, WhyNotProperties,
    WhyNotPropertiesKind, matchedByText, noMatchText, participationRows, whyNotProperties
} from '../utils/featureSetParticipation'

// The server decides which feature sets include the component or branch, with which status and through which
// entry; this view shows its answer as text and explains, from the component's own properties, why a feature set
// may be missing. Every key, value and pattern text is a text child: none is bound to an attribute.
const props = defineProps<{
    mode: 'component' | 'branch'
    componentUuid?: string
    branchUuid?: string
    branchName?: string
    componentName?: string
}>()

enum LoadState {
    LOADING = 'LOADING',
    ERROR = 'ERROR',
    LOADED = 'LOADED'
}

const state = ref<LoadState>(LoadState.LOADING)
const rows = ref<ParticipationRow[]>([])
const propertiesBlock = ref<WhyNotProperties>({ kind: WhyNotPropertiesKind.HIDDEN })
const whyNotExpanded = ref<string[]>([])

const isBranch = computed(() => props.mode === ParticipationMode.BRANCH)
const heading = computed(() => {
    const name = isBranch.value ? props.branchName : props.componentName
    return `Feature Sets Including This ${isBranch.value ? 'Branch' : 'Component'}` + (name ? `: ${name}` : '')
})

function onWhyNotExpanded (names: string[]) {
    whyNotExpanded.value = names
}

function statusTagType (status: string): 'success' | 'info' | 'warning' | 'default' {
    if (status === 'REQUIRED') return 'success'
    if (status === 'TRANSIENT') return 'info'
    if (status === 'JOB') return 'info'
    if (status === 'IGNORED') return 'warning'
    return 'default'
}

const PRE_WRAP = 'white-space: pre-wrap'
// Cells are rendered by the data table, so scoped classes do not reach them: use inline styles.
const INCLUDED_BY_STYLE = { display: 'inline-flex', flexWrap: 'wrap', gap: '4px', alignItems: 'center' }
const MATCHED_ENTRY_STYLE = { display: 'inline-flex', gap: '4px', alignItems: 'center' }
const MUTED_STYLE = { color: '#777' }

function includedByCell (row: ParticipationRow): VNodeChild {
    const by = row.includedBy
    if (by.kind === IncludedByKind.MANUAL) return INCLUDED_BY_MANUAL
    if (by.kind === IncludedByKind.PATTERN) return INCLUDED_BY_PATTERN
    if (by.kind === IncludedByKind.NAME_PATTERN) {
        return h('span', { style: INCLUDED_BY_STYLE, 'data-testid': 'included-by' }, [
            h('span', null, INCLUDED_BY_NAME_PATTERN),
            h('code', { style: PRE_WRAP, 'data-testid': 'name-pattern' }, by.text)
        ])
    }
    const matched = by.matched
    let detail: VNodeChild
    if (matched.kind === MatchedByKind.SHOWN) {
        detail = matched.entries.map(entry => h('span', { style: MATCHED_ENTRY_STYLE, 'data-testid': 'matched-by' }, [
            h(NTag, { size: 'small' }, {
                default: () => h('span', { style: PRE_WRAP, 'data-testid': 'matched-by-entry' }, matchedByText(entry))
            }),
            h(NTag, { size: 'small', title: entry.source }, { default: () => sourceLabel(entry.source) })
        ]))
    } else if (matched.kind === MatchedByKind.HIDDEN) {
        detail = h('span', { style: MUTED_STYLE }, MATCHED_HIDDEN_TEXT)
    } else {
        detail = NONE_PLACEHOLDER
    }
    return h('span', { style: INCLUDED_BY_STYLE, 'data-testid': 'included-by' }, [
        h('span', null, INCLUDED_BY_PROPERTY_PATTERN), detail
    ])
}

const columns = computed<DataTableColumns<ParticipationRow>>(() => [
    {
        title: 'Product',
        key: 'product',
        render: (row) => h(
            RouterLink,
            { to: { name: 'ProductsOfOrg', params: { orguuid: row.org, compuuid: row.productUuid } } },
            { default: () => row.productName }
        )
    },
    {
        title: 'Feature Set',
        key: 'featureSet',
        render: (row) => h(
            RouterLink,
            { to: { name: 'ProductsOfOrg', params: { orguuid: row.org, compuuid: row.productUuid, branchuuid: row.featureSetUuid } } },
            { default: () => row.featureSetName }
        )
    },
    ...(isBranch.value
        ? []
        : [{ title: 'Branch', key: 'branch', render: (row: ParticipationRow) => row.branchName ?? NONE_PLACEHOLDER }]),
    {
        title: 'Requirement Type',
        key: 'status',
        render: (row) => {
            const statusTag = h(NTag, { type: statusTagType(row.status), size: 'small' }, { default: () => row.status })
            if (!row.excluded) return statusTag
            return h('span', { style: { display: 'inline-flex', gap: '4px', alignItems: 'center' } }, [
                statusTag,
                h(NTag, { type: 'warning', size: 'small' }, { default: () => PARTICIPATION_EXCLUDED_TAG })
            ])
        }
    },
    {
        title: INCLUDED_BY_TITLE,
        key: 'includedBy',
        render: (row) => includedByCell(row)
    }
])

// Each load carries a number; the answer of a load that is no longer the latest is dropped.
let loadSeq = 0

async function load () {
    const seq = ++loadSeq
    state.value = LoadState.LOADING
    const branchMode = isBranch.value
    const variables = branchMode ? { branchUuid: props.branchUuid } : { componentUuid: props.componentUuid }
    const [participation, properties] = await Promise.allSettled([
        graphqlClient.query({
            query: branchMode ? graphqlQueries.FeatureSetParticipationOfBranchGql : graphqlQueries.FeatureSetParticipationOfComponentGql,
            variables,
            fetchPolicy: 'no-cache'
        }),
        graphqlClient.query({
            query: branchMode ? graphqlQueries.ParticipationPropertiesOfBranchGql : graphqlQueries.ParticipationPropertiesOfComponentGql,
            variables,
            fetchPolicy: 'no-cache'
        })
    ])
    if (seq !== loadSeq) return
    let propertiesResult: PropertiesResult
    if (properties.status === 'fulfilled') {
        const data: any = properties.value?.data
        propertiesResult = { failed: false, component: branchMode ? data?.branch?.componentDetails : data?.component }
    } else {
        propertiesResult = { failed: true }
    }
    propertiesBlock.value = whyNotProperties(propertiesResult)
    if (participation.status === 'rejected') {
        rows.value = []
        state.value = LoadState.ERROR
        return
    }
    const data: any = participation.value?.data
    rows.value = participationRows(branchMode ? data?.featureSetParticipationOfBranch : data?.featureSetParticipationOfComponent)
    whyNotExpanded.value = rows.value.length ? [] : [WHY_NOT_NAME]
    state.value = LoadState.LOADED
}

onMounted(load)
watch(() => [props.mode, props.componentUuid, props.branchUuid], load)
</script>

<style scoped>
.featureSetParticipation {
    padding: 8px;
}
.muted { color: #777; }
.whyNot { margin-top: 1rem; }
</style>
