<template>
    <div v-if="view || loadError || edited" class="package-rules" data-testid="package-rules">
        <strong>Package rules (Dependency-Track CEL)</strong>
        <div v-if="loadError" class="text-danger" data-testid="package-rules-load-error">{{ loadError }}</div>
        <template v-if="view">
            <div v-if="editBlocked" data-testid="package-rules-blocked">{{ editBlocked }}.</div>
            <div v-if="instance && !isUsed" data-testid="package-rules-not-used">{{ RULES_NOT_USED_HINT }}</div>
            <n-alert v-if="instance && isShared" class="package-rules-shared" type="info" :show-icon="false" data-testid="package-rules-shared">
                <p v-for="text in SHARED_RULES_HINTS" :key="text">{{ text }}</p>
            </n-alert>
            <div v-else-if="instance && isUsed" class="text-muted" data-testid="package-rules-own">{{ OWN_RULES_HINT }}</div>
            <div v-if="rulesChangedText(view)" class="text-muted" data-testid="package-rules-changed">{{ rulesChangedText(view) }}</div>
            <n-alert v-if="view.unreadable" type="error" :show-icon="false" data-testid="package-rules-unreadable">{{ UNREADABLE_TEXT }}</n-alert>
            <div v-else-if="!view.rules.length" data-testid="no-package-rules">{{ NO_RULES_TEXT }}</div>
            <template v-else>
                <!-- the same for every rule that is switched on and not refused, so it is said once -->
                <div v-if="common" data-testid="package-rules-state">
                    <n-tag size="small" :type="ruleStateTagType(common, view)">{{ common.syncState }}</n-tag>
                    {{ ruleStateText(common, view, isShared) }}
                    <p v-if="isLongCheck(common, view)" class="package-rules-advice" data-testid="package-rules-advice">{{ longCheckAdvice(view) }}</p>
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
                                <n-button size="tiny" :disabled="busy || !!editBlocked" :aria-label="`Edit ${rule.name}`" data-testid="edit-rule" @click="open(rule.id)">Edit</n-button>
                                <n-button size="tiny" :disabled="busy || !!editBlocked" :aria-label="`Delete ${rule.name}`" data-testid="delete-rule" @click="remove(rule.id)">Delete</n-button>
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
            <n-button size="small" :disabled="busy || !!editBlocked || view.rules.length >= view.maxRules"
                :title="view.rules.length >= view.maxRules ? `An instance has at most ${view.maxRules} rules` : ''" data-testid="add-rule" @click="open(null)">Add rule</n-button>
        </template>
        <!-- outside of the view: a later read that finds no rules to show must not take away what was typed -->
        <DtrackRuleEditor v-if="edited" :name="edited.name" :org="org" :initial="edited.rules" :rule-id="editedId" :shared="edited.isShared" @close="edited = null"
            @reload="reload" @saved="onSaved" />
    </div>
</template>

<script lang="ts" setup>
// The package rules of one internal Dependency-Track: what is stored, whether it is in effect, and the editor of a rule. For
// global administrators by the name of the instance, for the administrators of an organization by the organization, of which
// the server finds the instance; how that instance is used is then read with the rules. Every change sends the whole list with
// the revision it was read at. On a backend that does not have the rules nothing is shown.
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { NAlert, NButton, NTag } from 'naive-ui'
import Swal from 'sweetalert2'
import type { DependencyTrackInstance } from '@/utils/internalDtrack'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import DtrackRuleEditor from './DtrackRuleEditor.vue'
import { readRulesByName, readRulesOfOrg, saveRules, type RulesAnswer } from '@/utils/dtrackRulesApi'
import {
    FURTHER_CPE_HINT, NO_RULES_TEXT, OWN_RULES_HINT, REFUSED_NOT_COUNTED, RULES_NOT_USED_HINT, SHARED_RULES_HINTS,
    STATUS_TEXT, UNREADABLE_TEXT, VIOLATION_TYPE_TEXT, deleteRuleText, hasRefusedRule, isLongCheck, isRuleSetSettling, longCheckAdvice,
    missesFurtherCpes, ruleErrorText, ruleStateTagType, ruleStateText, rulesChangedText, stateRule, toInput, usedWorkText, workText,
    type DtrackComponentRuleSet
} from '@/utils/dtrackRules'

const props = defineProps<{
    /** The instance, for a global administrator. */
    name?: string
    /** The organization, for its administrators: neither a read nor a save then names an instance. */
    org?: string
    /** Whether several organizations can use the instance; with org it is read. */
    shared?: boolean
    /** Why the rules cannot be changed now, without a full stop; empty when they can. */
    editBlocked?: string
    /** The state of the instance as the page last read it, and what else the state of the rules follows: a change of either reads them again. */
    instanceState?: string
    follows?: string
}>()
const emit = defineEmits<{
    /** The rules changed, and with them what is applied on the instance as a whole. */
    (e: 'saved'): void
    /** With org: the instance the rules that are shown belong to. */
    (e: 'instance', instance: DependencyTrackInstance): void
    /** With org: it has left its instance, or uses it in another way, so the page around is to be read again. */
    (e: 'outdated'): void
    /** Whether the editor is open or about to open: this block has to stay on the page until it is not. */
    (e: 'editing', isEditing: boolean): void
}>()

const POLL_MS = 10_000

/** null as long as there is nothing to show, also on a backend that has the operation and does not answer it */
const view = shallowRef<DtrackComponentRuleSet | null>(null)
/** With org: the instance the rules belong to, or that there is none any more. */
const instance = shallowRef<DependencyTrackInstance | null>(null)
const loadError = ref('')
const busy = ref(false)
/** The rules as they were when the editor opened, and their instance: the edits belong to that revision and stay there. */
const edited = shallowRef<{ rules: DtrackComponentRuleSet, name: string, isShared: boolean } | null>(null)
/** null for a new rule */
const editedId = ref<string | null>(null)
let timer: ReturnType<typeof setTimeout> | undefined
let unmounted = false
let newestRead: Promise<boolean> | undefined

const common = computed(() => view.value && stateRule(view.value))
const isShared = computed(() => props.org ? instance.value?.sharing !== 'EXCLUSIVE' : !!props.shared)
const isUsed = computed(() => instance.value?.mode === 'INTERNAL')

onMounted(load)
watch(() => [props.instanceState, props.follows], () => load())
// at once: the answer that opens the editor can also be one that makes the page around out of date
watch(() => busy.value || !!edited.value, isEditing => emit('editing', isEditing), { flush: 'sync' })
onBeforeUnmount(() => {
    unmounted = true
    clearTimeout(timer)
})

/** Reads the rules and answers whether they are shown: those of a later read, when one or a save overtook it. */
function load (): Promise<boolean> {
    clearTimeout(timer)
    const read: Promise<boolean> = (props.org ? readRulesOfOrg(props.org) : readRulesByName(props.name!)).then(
        answer => {
            if (read !== newestRead) return newestRead!
            show(answer)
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

function show (answer: RulesAnswer) {
    const before = instance.value
    view.value = answer.rules
    instance.value = answer.instance
    loadError.value = ''
    if (answer.instance) {
        // one that is gone takes this block with it, so an open editor keeps it until it is closed
        if (answer.rules) emit('instance', answer.instance)
        if (before && (before.instanceName !== answer.instance.instanceName || before.mode !== answer.instance.mode)) emit('outdated')
    }
    schedulePoll()
}

/** Reads again in ten seconds until the rules are in effect; one read at a time. */
function schedulePoll () {
    clearTimeout(timer)
    if (unmounted || !view.value) return
    // for an organization nobody else reads whether the instance became ready
    const waits = !!props.org && view.value.rules.some(r => r.syncState === 'INSTANCE_NOT_READY')
    if (waits || isRuleSetSettling(view.value)) timer = setTimeout(load, POLL_MS)
}

/**
 * Reads what is stored now, since rules that are in effect are not read again by themselves, and answers it; undefined when it
 * could not be read, or when somebody else deleted the rule.
 */
async function current (id: string | null): Promise<DtrackComponentRuleSet | undefined> {
    const isRead = await load()
    if (unmounted || !isRead || !view.value) return
    if (!id || view.value.rules.some(r => r.id === id)) return view.value
    void showError('Somebody else deleted this rule.')
}

async function open (id: string | null) {
    busy.value = true
    const rules = await current(id)
    if (rules) {
        editedId.value = id
        edited.value = { rules, name: instance.value?.instanceName ?? props.name ?? '', isShared: isShared.value }
    }
    busy.value = false
}

function reload () {
    edited.value = null
    void load()
}

function onSaved (saved: DtrackComponentRuleSet) {
    edited.value = null
    const shown = view.value
    if (!shown || shown.assignment !== saved.assignment || (shown.revision ?? 0) > (saved.revision ?? 0)) {
        // a read during the save found the organization elsewhere, or a later save: what was saved here is not what is stored now
        void load()
    } else {
        // the answer of a read that is still on its way is older
        newestRead = Promise.resolve(true)
        show({ rules: saved, instance: instance.value })
    }
    emit('saved')
}

async function remove (id: string) {
    busy.value = true
    try {
        const from = await current(id)
        if (!from) return
        const rule = from.rules.find(r => r.id === id)!
        const confirm = await Swal.fire({
            titleText: `Delete the package rule "${rule.name}"?`,
            text: deleteRuleText(rule, isShared.value),
            icon: 'warning',
            showCancelButton: true,
            confirmButtonText: 'Yes, delete'
        })
        if (!confirm.isConfirmed) return
        const { ruleSet, errors } = await saveRules(props, from, from.rules.filter(r => r.id !== id).map(toInput))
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
    overflow-wrap: anywhere;
}
.package-rules-list { width: 100%; }
.package-rules-advice { margin: 4px 0 0; }
.package-rules-shared { width: 100%; }
.package-rules-shared p { margin: 0 0 6px; }
.package-rules-shared p:last-child { margin: 0; }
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
