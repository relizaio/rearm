<template>
    <div v-if="view || loadError || edited" class="package-rules" data-testid="package-rules">
        <strong>Package rules (Dependency-Track CEL)</strong>
        <div v-if="loadError" class="text-danger" data-testid="package-rules-load-error">{{ loadError }}</div>
        <template v-if="view">
            <n-alert v-if="view.unreadable" type="error" :show-icon="false" data-testid="package-rules-unreadable">{{ UNREADABLE_TEXT }}</n-alert>
            <div v-else-if="!view.rules.length" data-testid="no-package-rules">{{ NO_RULES_TEXT }}</div>
            <template v-else>
                <!-- the same for every rule that is switched on and not refused, so it is said once -->
                <div v-if="common" data-testid="package-rules-state">
                    <n-tag size="small" :type="ruleStateTagType(common, view)">{{ common.syncState }}</n-tag>
                    {{ ruleStateText(common, view, shared) }}
                    <p v-if="isLongCheck(common, view)" class="package-rules-advice" data-testid="package-rules-advice">{{ LONG_CHECK_ADVICE }}</p>
                </div>
                <div class="text-muted" data-testid="package-rules-work">
                    {{ usedWorkText(view) }}
                    <div v-if="hasRefusedRule(view)" data-testid="package-rules-not-counted">{{ REFUSED_NOT_COUNTED }}</div>
                </div>
                <div class="package-rules-list">
                    <div v-for="rule in view.rules" :key="rule.id" class="package-rule" :data-testid="'package-rule-' + rule.id">
                        <div class="package-rule-head">
                            <strong>{{ rule.name }}</strong>
                            <n-tag size="small" :type="ruleStateTagType(rule, view)" data-testid="rule-state">{{ rule.syncState }}</n-tag>
                            <span class="text-muted" data-testid="rule-kind">{{ VIOLATION_TYPE_TEXT[rule.violationType] ?? rule.violationType }} violation, {{ (STATUS_TEXT[rule.status] ?? rule.status).toLowerCase() }}</span>
                            <span class="package-rule-buttons">
                                <n-button size="tiny" :disabled="busy" :aria-label="`Edit ${rule.name}`" data-testid="edit-rule" @click="open(rule.id)">Edit</n-button>
                                <n-button size="tiny" :disabled="busy" :aria-label="`Delete ${rule.name}`" data-testid="delete-rule" @click="remove(rule)">Delete</n-button>
                            </span>
                        </div>
                        <div v-if="rule.description" class="package-rule-text">{{ rule.description }}</div>
                        <n-alert v-if="rule.syncState === 'REFUSED'" type="error" :show-icon="false" data-testid="rule-refusal">
                            <div class="package-rule-text" data-testid="rule-refusal-reason">{{ rule.refusal }}</div>
                            {{ ruleStateText(rule, view) }}
                        </n-alert>
                        <div v-else-if="rule.syncState === 'DISABLED'" class="text-muted" data-testid="rule-off">{{ ruleStateText(rule, view) }}</div>
                        <div v-if="workText(rule)" class="text-muted" data-testid="rule-work">
                            Work: {{ workText(rule) }}<template v-if="rule.workPart">; costliest: {{ rule.workPart }}</template>.
                        </div>
                        <div v-if="missesFurtherCpes(rule)" class="text-muted" data-testid="rule-further-cpe">{{ FURTHER_CPE_HINT }}</div>
                    </div>
                </div>
            </template>
            <n-button size="small" :disabled="busy || view.rules.length >= view.maxRules"
                :title="view.rules.length >= view.maxRules ? `An instance has at most ${view.maxRules} rules` : ''" data-testid="add-rule" @click="open(null)">Add rule</n-button>
        </template>
        <!-- outside of the view: a later read that finds no rules to show must not take away what was typed -->
        <DtrackRuleEditor v-if="edited" :name="name" :initial="edited" :rule-id="editedId" :shared="shared" @close="edited = null"
            @reload="reload" @saved="onSaved" />
    </div>
</template>

<script lang="ts" setup>
// The package rules of one internal Dependency-Track: what is stored, whether it is in effect, and the editor of a rule.
// Every change sends the whole list with the revision it was read at. On a backend that does not have the rules nothing is
// shown.
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { NAlert, NButton, NTag } from 'naive-ui'
import Swal from 'sweetalert2'
import graphqlClient from '@/utils/graphql'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import DtrackRuleEditor from './DtrackRuleEditor.vue'
import {
    FURTHER_CPE_HINT, INTERNAL_DTRACK_COMPONENT_RULES_QUERY, LONG_CHECK_ADVICE, NO_RULES_TEXT, REFUSED_NOT_COUNTED,
    SAVE_INTERNAL_DTRACK_COMPONENT_RULES, STATUS_TEXT, UNREADABLE_TEXT, VIOLATION_TYPE_TEXT, deleteRuleText, hasRefusedRule,
    isLongCheck, isRuleSetSettling, missesFurtherCpes, ruleErrorText, ruleStateTagType, ruleStateText, stateRule, toInput,
    usedWorkText, workText, type DtrackComponentRule, type DtrackComponentRuleSaveResult, type DtrackComponentRuleSet
} from '@/utils/dtrackRules'

const props = defineProps<{
    name: string
    /** Whether several organizations can use the instance. */
    shared?: boolean
    /** The state of the instance as the page last read it, and what else the state of the rules follows: a change of either reads them again. */
    instanceState?: string
    follows?: string
}>()
/** The rules changed, and with them what is applied on the instance as a whole. */
const emit = defineEmits<{ (e: 'saved'): void }>()

const POLL_MS = 10_000

/** null as long as there is nothing to show, also on a backend that has the operation and does not answer it */
const view = shallowRef<DtrackComponentRuleSet | null>(null)
const loadError = ref('')
const busy = ref(false)
/** The rules as they were when the editor opened: the edits belong to that revision. */
const edited = shallowRef<DtrackComponentRuleSet | null>(null)
/** null for a new rule */
const editedId = ref<string | null>(null)
let timer: ReturnType<typeof setTimeout> | undefined
let unmounted = false
let newestRead: Promise<boolean> | undefined

const common = computed(() => view.value && stateRule(view.value))

onMounted(load)
watch(() => [props.instanceState, props.follows], () => load())
onBeforeUnmount(() => {
    unmounted = true
    clearTimeout(timer)
})

/** Reads the rules and answers whether they are shown: those of a later read, when one or a save overtook it. */
function load (): Promise<boolean> {
    clearTimeout(timer)
    const read: Promise<boolean> = readRules().then(
        rules => {
            if (read !== newestRead) return newestRead!
            show(rules)
            return true
        },
        err => {
            if (read !== newestRead) return newestRead!
            if (!isSchemaDriftError(err)) {
                console.error(err)
                loadError.value = 'Could not load the package rules.'
            }
            schedulePoll()
            return false
        })
    newestRead = read
    return read
}

async function readRules (): Promise<DtrackComponentRuleSet | null> {
    const resp = await graphqlClient.query<{ internalDtrackComponentRules: DtrackComponentRuleSet | null }>({
        query: INTERNAL_DTRACK_COMPONENT_RULES_QUERY,
        variables: { name: props.name },
        fetchPolicy: 'no-cache'
    })
    return resp.data?.internalDtrackComponentRules ?? null
}

function show (rules: DtrackComponentRuleSet | null) {
    view.value = rules
    loadError.value = ''
    schedulePoll()
}

/** Reads again in ten seconds until the rules are in effect; one read at a time. */
function schedulePoll () {
    clearTimeout(timer)
    if (!unmounted && view.value && isRuleSetSettling(view.value)) timer = setTimeout(load, POLL_MS)
}

/** Opens the editor on what is stored now: rules that are in effect are not read again by themselves. */
async function open (id: string | null) {
    busy.value = true
    const isRead = await load()
    busy.value = false
    if (!isRead || !view.value) return
    if (id && !view.value.rules.some(r => r.id === id)) {
        void showError('Somebody else deleted this rule.')
        return
    }
    editedId.value = id
    edited.value = view.value
}

function reload () {
    edited.value = null
    void load()
}

function onSaved (saved: DtrackComponentRuleSet) {
    // the answer of a read that is still on its way is older
    newestRead = Promise.resolve(true)
    edited.value = null
    show(saved)
    emit('saved')
}

async function remove (rule: DtrackComponentRule) {
    const from = view.value!
    const confirm = await Swal.fire({
        titleText: `Delete the package rule "${rule.name}"?`,
        text: deleteRuleText(rule),
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, delete'
    })
    if (!confirm.isConfirmed) return
    busy.value = true
    try {
        const resp = await graphqlClient.mutate<{ saveInternalDtrackComponentRules: DtrackComponentRuleSaveResult }>({
            mutation: SAVE_INTERNAL_DTRACK_COMPONENT_RULES,
            variables: { name: props.name, rules: { rules: from.rules.filter(r => r.id !== rule.id).map(toInput), expectedRevision: from.revision } },
            fetchPolicy: 'no-cache'
        })
        const { ruleSet, errors } = resp.data!.saveInternalDtrackComponentRules
        if (ruleSet) onSaved(ruleSet)
        else await showError(errors.map(ruleErrorText).join(' '))
    } catch (err) {
        void showError(graphqlRefusalText(err))
        // a refusal often means that the list on the page is out of date
        void load()
    } finally {
        busy.value = false
    }
}

function showError (text: string) {
    return Swal.fire({ titleText: 'Error!', text, icon: 'error' })
}
</script>

<style scoped>
.package-rules {
    display: grid;
    /* a long name or expression wraps and does not widen the block */
    grid-template-columns: minmax(0, 1fr);
    gap: 4px;
    justify-items: start;
    margin-top: 12px;
}
.package-rules-list { width: 100%; }
.package-rules-advice { margin: 4px 0 0; }
.package-rule {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 4px;
    padding: 8px 0;
    border-top: 1px solid #e0e0e6;
}
.package-rule-head {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 4px 8px;
}
.package-rule-buttons {
    display: flex;
    gap: 8px;
    margin-left: auto;
}
.package-rule-text { white-space: pre-line; }
.text-muted { color: #666; }
</style>
