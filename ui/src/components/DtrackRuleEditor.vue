<template>
    <!-- closed by its buttons only: a click beside it, or Escape in the confirmation, must not drop the edits -->
    <n-modal show preset="card" :title="stored ? `Package rule of ${name}` : `New package rule of ${name}`" style="width: 820px; max-width: 95vw;"
        :mask-closable="false" :close-on-esc="false" :closable="false" :trap-focus="!saving">
        <div ref="form" class="rule-editor" data-testid="rule-editor">
            <n-alert v-if="initial.unreadable" type="warning" :show-icon="false" data-testid="editor-unreadable">{{ UNREADABLE_TEXT }}</n-alert>
            <div>
                <strong>Name</strong>
                <n-input v-model:value="draft.name" :status="statusOf('name')" placeholder="Name" data-testid="rule-name" />
                <div class="text-muted rule-editor-note">{{ shared ? SHARED_NAME_HINT : NAME_HINT }}</div>
                <DtrackRuleFieldErrors :errors="errorsOf('name')" field="name" />
            </div>
            <div>
                <strong>Description</strong>
                <n-input v-model:value="draft.description" :status="statusOf('description')" type="textarea" :autosize="{ minRows: 1, maxRows: 5 }"
                    placeholder="Optional" data-testid="rule-description" />
                <DtrackRuleFieldErrors :errors="errorsOf('description')" field="description" />
            </div>
            <div>
                <strong>Violation type</strong>
                <n-select v-model:value="draft.violationType" :options="TYPE_OPTIONS" data-testid="rule-type" />
                <div class="text-muted rule-editor-note">{{ TYPE_HINT }}</div>
                <DtrackRuleFieldErrors :errors="errorsOf('violationType')" field="violationType" />
            </div>
            <div>
                <strong>Status</strong>
                <n-radio-group v-model:value="draft.status" class="rule-editor-status" data-testid="rule-status">
                    <n-radio v-for="(text, status) in STATUS_TEXT" :key="status" :value="status">{{ text }}</n-radio>
                </n-radio-group>
                <DtrackRuleFieldErrors :errors="errorsOf('status')" field="status" />
            </div>
            <div>
                <strong>Dependency-Track expression (CEL)</strong>
                <n-input v-model:value="draft.expression" class="rule-editor-expression" :status="statusOf('expression')" type="textarea"
                    :autosize="{ minRows: 4, maxRows: 14 }" :input-props="{ spellcheck: false, autocapitalize: 'off', autocomplete: 'off' }"
                    placeholder="true for the packages to report" data-testid="rule-expression" />
                <DtrackRuleFieldErrors :errors="errorsOf('expression')" field="expression" />
            </div>
            <n-collapse :default-expanded-names="stored ? [] : ['examples']">
                <n-collapse-item title="Examples" name="examples">
                    <div v-for="e in RULE_EXAMPLES" :key="e.expression" class="rule-editor-example">
                        <div>
                            {{ e.text }}
                            <code>{{ e.expression }}</code>
                        </div>
                        <n-button size="tiny" :disabled="!!draft.expression.trim()" :title="draft.expression.trim() ? 'Empty the expression first' : ''"
                            :aria-label="`Use the example: ${e.text}`" data-testid="use-example" @click="draft.expression = e.expression">Use</n-button>
                    </div>
                </n-collapse-item>
                <n-collapse-item title="What a rule sees, and what it does not" name="help">
                    <ul class="rule-editor-help" data-testid="rule-help">
                        <li v-for="text in RULE_HELP" :key="text">{{ text }}</li>
                    </ul>
                </n-collapse-item>
            </n-collapse>
            <n-alert v-if="errors.length" type="error" :show-icon="false" data-testid="rule-refused">
                <strong>Refused. Nothing was saved.</strong>
                <div v-if="!otherErrors.length">Correct what is marked above.</div>
                <div v-for="(text, i) in otherErrors" :key="i">{{ text }}</div>
            </n-alert>
            <n-alert v-if="saveError" type="warning" :show-icon="false" data-testid="rule-not-saved">
                <strong>The save did not go through.</strong> Your text is still here.
                <div>{{ saveError }}</div>
                <n-button size="small" data-testid="reload-rules" @click="emit('reload')">Discard my changes and reload</n-button>
            </n-alert>
            <div v-if="sending" class="text-muted" data-testid="rule-checking">{{ CHECKING_TEXT }}</div>
        </div>
        <template #footer>
            <n-space justify="end">
                <n-button :disabled="saving" data-testid="cancel-rule" @click="emit('close')">Cancel</n-button>
                <n-button type="primary" :loading="saving" :disabled="saving" data-testid="save-rule" @click="save">Save</n-button>
            </n-space>
        </template>
    </n-modal>
</template>

<script lang="ts" setup>
// One package rule of an internal Dependency-Track. The save sends the whole list as it was read when the editor opened, with
// this rule changed or added, and names that revision: a change somebody else made meanwhile is refused and not overwritten. For
// an organization it also sends back the assignment that was read, so it cannot land on another instance.
import { computed, nextTick, reactive, ref, shallowRef } from 'vue'
import { NAlert, NButton, NCollapse, NCollapseItem, NInput, NModal, NRadio, NRadioGroup, NSelect, NSpace } from 'naive-ui'
import Swal from 'sweetalert2'
import graphqlClient from '@/utils/graphql'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import {
    DEPENDENCY_TRACK_INSTANCE_QUERY, INTERNAL_DTRACK_INSTANCES_QUERY, type DependencyTrackInstance, type InternalDtrackInstance
} from '@/utils/internalDtrack'
import { NOT_ASSIGNED_TEXT } from '@/utils/licensePolicy'
import { saveRules } from '@/utils/dtrackRulesApi'
import DtrackRuleFieldErrors from './DtrackRuleFieldErrors.vue'
import {
    RULE_EXAMPLES, RULE_HELP, STATUS_TEXT, TYPE_HINT, UNREADABLE_TEXT, VIOLATION_TYPE_TEXT, orgRuleConfirmText, ruleConfirmText,
    ruleErrorText, ruleNeedsConfirmation, toInput, type DtrackComponentRuleError, type DtrackComponentRuleInput,
    type DtrackComponentRuleSet
} from '@/utils/dtrackRules'

const props = defineProps<{
    /** of the instance */
    name: string
    /** The organization whose administrator edits; without it the instance is saved by its name. */
    org?: string
    /** the rules as they were when the editor opened */
    initial: DtrackComponentRuleSet
    /** null for a new rule */
    ruleId: string | null
    shared?: boolean
}>()
const emit = defineEmits<{
    (e: 'close'): void
    (e: 'reload'): void
    (e: 'saved', rules: DtrackComponentRuleSet): void
}>()

const NAME_HINT = 'Shown on the violations the rule raises.'
const SHARED_NAME_HINT = 'Shown on the violations the rule raises, in every organization that uses this Dependency-Track.'
const CHECKING_TEXT = 'Saving. Dependency-Track checks a new expression first, which can take up to half a minute.'
const FIELDS = ['name', 'description', 'violationType', 'status', 'expression']
const TYPE_OPTIONS = Object.entries(VIOLATION_TYPE_TEXT).map(([value, label]) => ({ value, label }))

const { initial } = props
const stored = initial.rules.find(r => r.id === props.ruleId)
const index = stored ? initial.rules.indexOf(stored) : initial.rules.length
const draft = reactive({
    name: stored?.name ?? '',
    description: stored?.description ?? '',
    expression: stored?.expression ?? '',
    violationType: stored?.violationType ?? 'OPERATIONAL',
    status: stored?.status ?? 'ACTIVE'
})

const form = ref<HTMLElement>()
const saving = ref(false)
const sending = ref(false)
/** What has to be corrected. */
const errors = shallowRef<DtrackComponentRuleError[]>([])
/** Why the save got no verdict. */
const saveError = ref('')

const isAtField = (e: DtrackComponentRuleError) => e.ruleIndex === index && FIELDS.includes(e.field)
const errorsOf = (field: string) => errors.value.filter(e => isAtField(e) && e.field === field)
const statusOf = (field: string) => errorsOf(field).length ? 'error' : undefined
/** Those that have no field here: about the list, or about another rule of it. */
const otherErrors = computed(() => errors.value.filter(e => !isAtField(e)).map(e => {
    const other = e.ruleIndex === index ? undefined : initial.rules[e.ruleIndex]
    return other ? `Rule "${other.name}": ${ruleErrorText(e)}` : ruleErrorText(e)
}))

/** The question before the save; who uses the instance can have changed since the page was opened. */
async function question (next: DtrackComponentRuleInput): Promise<string> {
    if (props.org) {
        const resp = await graphqlClient.query<{ dependencyTrackInstance: DependencyTrackInstance }>({
            query: DEPENDENCY_TRACK_INSTANCE_QUERY,
            variables: { org: props.org },
            fetchPolicy: 'no-cache'
        })
        const { assignment, sharing, mode } = resp.data!.dependencyTrackInstance
        if (assignment !== 'ASSIGNED') throw new Error(NOT_ASSIGNED_TEXT)
        return orgRuleConfirmText(next.violationType, sharing, mode === 'INTERNAL')
    }
    const resp = await graphqlClient.query<{ internalDependencyTrackInstances: InternalDtrackInstance[] }>({
        query: INTERNAL_DTRACK_INSTANCES_QUERY,
        fetchPolicy: 'no-cache'
    })
    const instance = resp.data!.internalDependencyTrackInstances.find(i => i.name === props.name)
    if (!instance) throw new Error(`${props.name} is not in the deployment configuration any more.`)
    return ruleConfirmText(next.violationType, instance.organizationCount)
}

async function save () {
    errors.value = []
    saveError.value = ''
    saving.value = true
    const next: DtrackComponentRuleInput = { id: stored?.id ?? null, ...draft, description: draft.description || null }
    try {
        if (ruleNeedsConfirmation(stored, next)) {
            const text = await question(next)
            // the editor keeps the focus to itself until it has seen that a save is on its way
            await nextTick()
            const confirm = await Swal.fire({
                titleText: `Save the package rule "${next.name.trim()}"?`,
                text,
                icon: 'warning',
                showCancelButton: true,
                confirmButtonText: 'Yes, save'
            })
            if (!confirm.isConfirmed) return
        }
        sending.value = true
        const rules = initial.rules.map(toInput)
        rules[index] = next
        const result = await saveRules(props, initial, rules)
        if (result.ruleSet) emit('saved', result.ruleSet)
        else errors.value = result.errors
    } catch (err: any) {
        saveError.value = graphqlRefusalText(err)
    } finally {
        saving.value = false
        sending.value = false
    }
    await nextTick()
    form.value?.querySelector('[data-rule-error]')?.scrollIntoView?.({ block: 'center' })
}
</script>

<style scoped>
.rule-editor {
    display: grid;
    /* a long word wraps and does not widen the editor on a phone */
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
    overflow-wrap: anywhere;
}
.rule-editor-status { display: block; }
.rule-editor-note { font-size: 0.85em; }
.rule-editor-expression { font-family: monospace; }
.rule-editor-example {
    display: flex;
    align-items: start;
    justify-content: space-between;
    gap: 12px;
    margin-bottom: 8px;
}
.rule-editor-example code { display: block; }
.rule-editor-help {
    margin: 0;
    padding-left: 18px;
}
.text-muted { color: #666; }
.rule-editor-help li { margin-bottom: 8px; }
</style>
