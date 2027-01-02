<template>
    <div style="width: 100%;">
        <!-- Mode toggle -->
        <!-- Controlled, not v-model: switchMode decides whether the switch happens (an incomplete
             builder or unparseable CEL stays put), so the mode must not change before it runs. -->
        <n-radio-group v-if="!celOnly" :value="mode" size="small" style="margin-bottom: 10px;" @update:value="switchMode">
            <n-radio-button value="builder">Visual Builder</n-radio-button>
            <n-radio-button value="cel">CEL Expression</n-radio-button>
        </n-radio-group>

        <!-- Builder mode -->
        <div v-if="mode === 'builder'">
            <n-alert v-if="!canParseCurrentCel" type="warning" style="margin-bottom: 10px; font-size: 13px;">
                This expression cannot be represented in the visual builder. Edit in CEL mode.
            </n-alert>
            <template v-else>
                <!-- Task 1: metrics variables default to 0 on unscanned
                     releases, so "criticalVulns > 0" silently passes before
                     scanning completes. Warn whenever METRICS is present
                     without the rule-level scan-readiness guard, plus a
                     one-click fix that flips Wait-for-first-scan ON on
                     the parent rule. The button emits an event up — the
                     guard lives on the rule, not on the CEL itself, which
                     is the correct shape for both single-branch and
                     else-branch rules. -->
                <n-alert v-if="hasMetricsWithoutFirstScanned" type="warning" style="margin-bottom: 10px; font-size: 13px;">
                    <div>This rule reads release metrics but doesn't gate on <strong>First Scanned</strong>. Releases without scans treat all metrics as 0, so the rule will silently pass on unscanned releases.</div>
                    <n-button size="tiny" type="warning" style="margin-top: 6px;" @click="enableFirstScannedGuard">
                        Enable Wait for First Scan
                    </n-button>
                </n-alert>
                <!-- Top-level operator (only when >1 group) -->
                <div v-if="builderState.groups.length > 1" style="margin-bottom: 8px; display: flex; align-items: center; gap: 8px;">
                    <span style="font-size: 13px;">Match groups by:</span>
                    <n-radio-group v-model:value="builderState.topOperator" size="small">
                        <n-radio value="AND">All (AND)</n-radio>
                        <n-radio value="OR">Any (OR)</n-radio>
                    </n-radio-group>
                </div>

                <!-- Groups -->
                <div
                    v-for="(group, gi) in builderState.groups"
                    :key="gi"
                    style="border: 1px solid #e0e0e6; border-radius: 6px; padding: 10px 12px; margin-bottom: 8px; background: #fafafa;"
                >
                    <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 6px;">
                        <div style="display: flex; align-items: center; gap: 8px;">
                            <span style="font-size: 12px; color: #666; font-weight: 500;">Group {{ gi + 1 }}</span>
                            <template v-if="group.conditions.length > 1">
                                <span style="font-size: 12px; color: #666;">match:</span>
                                <n-radio-group v-model:value="group.operator" size="small">
                                    <n-radio value="AND">All</n-radio>
                                    <n-radio value="OR">Any</n-radio>
                                </n-radio-group>
                            </template>
                        </div>
                        <n-button
                            v-if="builderState.groups.length > 1"
                            size="tiny"
                            type="error"
                            quaternary
                            @click="removeGroup(gi)"
                        >Remove Group</n-button>
                    </div>

                    <!-- Conditions -->
                    <div
                        v-for="(cond, ci) in group.conditions"
                        :key="ci"
                        style="display: flex; align-items: center; gap: 8px; margin-bottom: 6px; flex-wrap: wrap;"
                    >
                        <n-select
                            :value="cond.type"
                            :options="conditionTypeOptions"
                            size="small"
                            style="width: 160px;"
                            @update:value="changeConditionType(group, ci, $event)"
                        />

                        <!-- LIFECYCLE -->
                        <template v-if="cond.type === 'LIFECYCLE'">
                            <n-select
                                v-model:value="(cond as LifecycleCondition).lifecycles"
                                :options="lifecycleOptions"
                                size="small"
                                multiple
                                style="min-width: 200px; flex: 1;"
                                placeholder="Select lifecycles"
                            />
                        </template>

                        <!-- BRANCH_TYPE -->
                        <template v-else-if="cond.type === 'BRANCH_TYPE'">
                            <n-select
                                v-model:value="(cond as BranchTypeCondition).branchTypes"
                                :options="branchTypeOptions"
                                size="small"
                                multiple
                                style="min-width: 200px; flex: 1;"
                                placeholder="Select branch types"
                            />
                        </template>

                        <!-- APPROVAL_ENTRY -->
                        <template v-else-if="cond.type === 'APPROVAL_ENTRY'">
                            <n-select
                                v-model:value="(cond as ApprovalEntryCondition).approvalEntry"
                                :options="approvalEntryOptions"
                                size="small"
                                style="min-width: 180px; flex: 1;"
                                placeholder="Select approval entry"
                            >
                                <template #empty>
                                    <span style="font-size: 12px;">No approval entries: this component has no approval policy. Assign one in Core Settings first.</span>
                                </template>
                            </n-select>
                            <n-select
                                v-model:value="(cond as ApprovalEntryCondition).approvalState"
                                :options="approvalStateOptions"
                                size="small"
                                style="width: 150px;"
                            />
                        </template>

                        <!-- ANY_APPROVAL -->
                        <template v-else-if="cond.type === 'ANY_APPROVAL'">
                            <span style="font-size: 13px;">Any approval is</span>
                            <n-select
                                v-model:value="(cond as AnyApprovalCondition).approvalState"
                                :options="approvalStateOptions"
                                size="small"
                                style="width: 150px;"
                            />
                        </template>

                        <!-- METRICS -->
                        <template v-else-if="cond.type === 'METRICS'">
                            <n-select
                                v-model:value="(cond as MetricsCondition).metricField"
                                :options="metricFieldOptions"
                                size="small"
                                style="min-width: 200px; flex: 1;"
                            />
                            <n-select
                                v-model:value="(cond as MetricsCondition).operator"
                                :options="compOpOptions"
                                size="small"
                                style="width: 80px;"
                            />
                            <n-input-number
                                v-model:value="(cond as MetricsCondition).value"
                                size="small"
                                style="width: 90px;"
                                :min="0"
                            />
                        </template>

                        <!-- FIRST_SCANNED -->
                        <template v-else-if="cond.type === 'FIRST_SCANNED'">
                            <n-select
                                v-model:value="(cond as FirstScannedCondition).present"
                                :options="[{label: 'Present', value: true}, {label: 'Not Present', value: false}]"
                                size="small"
                                style="width: 160px;"
                            />
                        </template>

                        <!-- BOM_SCAN_STATE -->
                        <template v-else-if="cond.type === 'BOM_SCAN_STATE'">
                            <n-select
                                v-model:value="(cond as BomScanStateCondition).operator"
                                :options="bomScanStateOperatorOptions"
                                size="small"
                                style="width: 80px;"
                            />
                            <n-select
                                v-model:value="(cond as BomScanStateCondition).state"
                                :options="bomScanStateOptions"
                                size="small"
                                style="min-width: 200px;"
                            />
                        </template>

                        <!-- Delete condition -->
                        <n-button size="tiny" quaternary type="error" @click="removeCondition(group, ci)">×</n-button>
                    </div>

                    <n-button size="tiny" dashed @click="addCondition(group)">+ Add Condition</n-button>
                </div>

                <n-button size="small" dashed @click="addGroup" style="margin-top: 2px;">+ Add Group</n-button>

                <n-alert v-if="issues.length" type="error" style="margin-top: 10px; font-size: 13px;" data-testid="cel-builder-issues">
                    <div>This condition is incomplete and cannot be saved:</div>
                    <ul style="margin: 4px 0 0 0; padding-left: 18px;">
                        <li v-for="(issue, i) in issues" :key="i">{{ issue }}</li>
                    </ul>
                </n-alert>
                <div v-else-if="compiledCel" style="margin-top: 10px;">
                    <div style="font-size: 12px; color: #888; margin-bottom: 2px;">Saved as CEL:</div>
                    <code style="display: block; font-size: 12px; white-space: pre-wrap; word-break: break-all; background: #f4f4f6; padding: 4px 6px; border-radius: 4px;" data-testid="cel-builder-compiled">{{ compiledCel }}</code>
                </div>
            </template>
        </div>

        <!-- CEL mode -->
        <div v-else>
            <div style="display: flex; align-items: flex-start; gap: 6px;">
                <n-input
                    :value="celText"
                    type="textarea"
                    :rows="4"
                    style="font-family: monospace; flex: 1;"
                    :placeholder="placeholder || 'release.lifecycle == &quot;ASSEMBLED&quot; &amp;&amp; release.criticalVulns == 0'"
                    @update:value="onCelInput"
                />
                <n-popover
                    trigger="click"
                    placement="bottom-end"
                    :width="880"
                    style="max-height: 70vh; overflow: auto;"
                >
                    <template #trigger>
                        <n-icon size="16" style="margin-top: 6px; cursor: help; color: #888;" title="CEL help"><QuestionCircle20Regular /></n-icon>
                    </template>
                    <div>
                        <div style="margin-bottom: 4px; font-size: 11px; color: #888;">
                            Click the <n-icon size="12" style="vertical-align: middle;"><ClipboardPaste20Regular /></n-icon> icon to insert into the editor (appended with <code>&amp;&amp;</code> when text already exists).
                        </div>
                        <strong>Available variables:</strong>
                        <table style="border-collapse: collapse; margin-top: 6px; font-size: 12px; width: 100%;">
                            <tbody>
                                <tr v-for="v in variableDocs" :key="v.name">
                                    <td style="padding: 2px 6px 2px 0; white-space: nowrap;">
                                        <n-icon
                                            size="14"
                                            class="clickable"
                                            style="color: #888; vertical-align: middle;"
                                            title="Paste into editor"
                                            @click="insertSnippet(v.snippet)"
                                        ><ClipboardPaste20Regular /></n-icon>
                                    </td>
                                    <td style="padding: 2px 8px 2px 0; white-space: nowrap;"><code v-html="v.display"></code></td>
                                    <td v-html="v.desc"></td>
                                </tr>
                            </tbody>
                        </table>
                        <div v-if="isPro" style="margin-top: 10px;" data-testid="cel-package-rules">{{ PACKAGE_RULES_NOTE }}</div>
                        <div style="margin-top: 10px;"><strong>Examples:</strong></div>
                        <table style="border-collapse: collapse; margin-top: 4px; font-size: 11px; width: 100%;">
                            <tbody>
                                <tr v-for="(ex, i) in exampleDocs" :key="i">
                                    <td style="padding: 2px 6px 2px 0; vertical-align: top; white-space: nowrap;">
                                        <n-icon
                                            size="14"
                                            class="clickable"
                                            style="color: #888;"
                                            title="Paste into editor"
                                            @click="insertSnippet(ex)"
                                        ><ClipboardPaste20Regular /></n-icon>
                                    </td>
                                    <td><code style="white-space: pre-wrap; word-break: break-all;">{{ ex }}</code></td>
                                </tr>
                            </tbody>
                        </table>
                    </div>
                </n-popover>
            </div>
            <div
                v-if="celText && !canParseCurrentCel && !celOnly"
                style="margin-top: 4px; font-size: 12px; color: #888;"
            >
                Note: this expression cannot be converted to visual builder.
            </div>
        </div>

        <!-- Error from parent -->
        <div v-if="error" style="color: #d03050; font-size: 12px; margin-top: 4px;">{{ error }}</div>
    </div>
</template>

<script lang="ts" setup>
import { computed, ref, reactive, watch, nextTick } from 'vue'
import { NRadioGroup, NRadioButton, NRadio, NSelect, NInputNumber, NButton, NAlert, NInput, NTooltip, NIcon, NPopover } from 'naive-ui'
import { QuestionCircle20Regular, ClipboardPaste20Regular } from '@vicons/fluent'
import { useStore } from 'vuex'
import constants from '../utils/constants'
import { isProEdition } from '../utils/editionCapabilities'
import {
    builderIssues, compile, parseCelToBuilder, BOM_SCAN_STATES,
    type ApprovalEntryCondition, type AnyApprovalCondition, type BomScanStateCondition, type BranchTypeCondition, type BuilderState,
    type Condition, type ConditionGroup, type ConditionType, type FirstScannedCondition,
    type LifecycleCondition, type MetricsCondition
} from '../utils/celConditionBuilder'

// ─── Props / Emits ───────────────────────────────────────────────────────────

interface Props {
    modelValue: string | null
    approvalEntryOptions: { label: string; value: string }[]
    placeholder?: string
    error?: string
    // From the parent rule editor: the rule's precondition CEL string.
    // When non-empty and it references `firstScanned`, the Task-1
    // METRICS-without-FIRST_SCANNED warning is suppressed — the
    // precondition already gates the whole rule on scan readiness.
    // Substring match is the cheap heuristic (no parsing).
    preconditionCelExpression?: string | null
    // Set on the precondition builder's own mount to suppress the
    // warning loop-back — the precondition would otherwise warn about
    // itself.
    suppressFirstScannedWarning?: boolean
    // Variables and examples that exist only in the caller's context —
    // action.* for an action guard, for instance. Appended to the shared
    // lists in the help popover rather than replacing them, because the
    // release.* activation is the same wherever CEL is written here.
    extraVariableDocs?: VariableDoc[]
    extraExampleDocs?: string[]
    // Hide the visual builder. Set where the expressions the caller writes
    // are about lists (dependencies, commits) that the builder has no
    // conditions for — offering a builder that cannot represent them only
    // produces a warning banner.
    celOnly?: boolean
}

const props = withDefaults(defineProps<Props>(), {
    placeholder: '',
    error: '',
    preconditionCelExpression: null,
    suppressFirstScannedWarning: false,
    extraVariableDocs: () => [],
    extraExampleDocs: () => [],
    celOnly: false
})

const emit = defineEmits<{
    (e: 'update:modelValue', value: string): void
    // Task 1 fix-up button asks the parent rule editor to set the
    // precondition CEL to a default first-scanned gate. Parent
    // receives the suggested CEL string and writes it to
    // preconditionCelExpression on the rule — single-branch and
    // else-branch rules get the same correct fix (the rule sits out
    // entirely on unscanned releases).
    (e: 'set-precondition', value: string): void
    // The builder's incomplete clauses, named; empty when it compiles. While non-empty the
    // builder emits no CEL, so the parent must not save -- it would save the previous value.
    (e: 'update:issues', value: string[]): void
}>()

// ─── Static option lists ─────────────────────────────────────────────────────

// Approval Entry is offered only when there is an entry to pick: with none -- the component has
// no approval policy -- the clause could never be completed.
const hasApprovalEntries = computed(() => props.approvalEntryOptions.length > 0)
const conditionTypeOptions = computed(() => [
    { label: 'Lifecycle',       value: 'LIFECYCLE' },
    { label: 'Branch Type',     value: 'BRANCH_TYPE' },
    hasApprovalEntries.value
        ? { label: 'Approval Entry', value: 'APPROVAL_ENTRY' }
        : { label: 'Approval Entry (no approval policy)', value: 'APPROVAL_ENTRY', disabled: true },
    { label: 'Any Approval',    value: 'ANY_APPROVAL' },
    { label: 'Metrics',         value: 'METRICS' },
    { label: 'First Scanned',   value: 'FIRST_SCANNED' },
    { label: 'BOM Scan State',  value: 'BOM_SCAN_STATE' }
])

const lifecycleOptions = constants.LifecycleValueOptions

const branchTypeOptions = [
    { label: 'Main',    value: 'BASE' },
    { label: 'Feature', value: 'FEATURE' },
    { label: 'Regular', value: 'REGULAR' },
    { label: 'Release', value: 'RELEASE' },
    { label: 'Develop', value: 'DEVELOP' },
    { label: 'Hotfix',  value: 'HOTFIX' }
]

const approvalStateOptions = [
    { label: 'Approved',     value: 'APPROVED' },
    { label: 'Disapproved',  value: 'DISAPPROVED' }
]

const metricFieldOptions = [
    { label: 'Critical Vulnerabilities',    value: 'criticalVulns' },
    { label: 'High Vulnerabilities',        value: 'highVulns' },
    { label: 'Medium Vulnerabilities',      value: 'mediumVulns' },
    { label: 'Low Vulnerabilities',         value: 'lowVulns' },
    { label: 'Unassigned Vulnerabilities',  value: 'unassignedVulns' },
    { label: 'Security Violations',         value: 'securityViolations' },
    { label: 'Operational Violations',      value: 'operationalViolations' },
    { label: 'License Violations',          value: 'licenseViolations' }
]

const bomScanStateOperatorOptions = [
    { label: '==', value: '==' },
    { label: '!=', value: '!=' }
]

const bomScanStateOptions = BOM_SCAN_STATES.map(s => ({ label: s, value: s }))

const compOpOptions = [
    { label: '==', value: '==' },
    { label: '!=', value: '!=' },
    { label: '>',  value: '>' },
    { label: '>=', value: '>=' },
    { label: '<',  value: '<' },
    { label: '<=', value: '<=' }
]

// ─── Docs for help popover ──────────────────────────────────────────────────

// This language is not that of the package rules, and both have a variable called component.
const PACKAGE_RULES_NOTE = 'Rules about single packages are written as Dependency-Track package rules, by an administrator of an '
    + 'organization that uses an internal Dependency-Track, on its Integrations page, or by a global administrator in System Settings.'
const store = useStore()
const isPro = computed(() => !!store?.getters.myuser && isProEdition(store.getters.myuser.installationType))

interface VariableDoc { name: string; snippet: string; display: string; desc: string }

const baseVariableDocs: VariableDoc[] = [
    { name: 'release.lifecycle',             snippet: 'release.lifecycle',             display: 'release.lifecycle',             desc: 'string — e.g. "ASSEMBLED", "GENERAL_AVAILABILITY"' },
    { name: 'release.version',               snippet: 'release.version',               display: 'release.version',               desc: 'string — e.g. "1.2.3"' },
    { name: 'release.branchType',            snippet: 'release.branchType',            display: 'release.branchType',            desc: 'string — "RELEASE", "HOTFIX", "FEATURE"' },
    { name: 'release.firstScanned',          snippet: 'release.firstScanned',          display: 'release.firstScanned',          desc: 'bool' },
    { name: 'release.criticalVulns',         snippet: 'release.criticalVulns',         display: 'release.criticalVulns',         desc: 'int' },
    { name: 'release.highVulns',             snippet: 'release.highVulns',             display: 'release.highVulns',             desc: 'int' },
    { name: 'release.mediumVulns',           snippet: 'release.mediumVulns',           display: 'release.mediumVulns',           desc: 'int' },
    { name: 'release.lowVulns',              snippet: 'release.lowVulns',              display: 'release.lowVulns',              desc: 'int' },
    { name: 'release.unassignedVulns',       snippet: 'release.unassignedVulns',       display: 'release.unassignedVulns',       desc: 'int' },
    { name: 'release.securityViolations',    snippet: 'release.securityViolations',    display: 'release.securityViolations',    desc: 'int' },
    { name: 'release.operationalViolations', snippet: 'release.operationalViolations', display: 'release.operationalViolations', desc: 'int' },
    { name: 'release.licenseViolations',     snippet: 'release.licenseViolations',     display: 'release.licenseViolations',     desc: 'int' },
    // --- BOM scan state: written by the metrics compute from the gathered BOMs ---
    { name: 'release.bomScanState',        snippet: 'release.bomScanState == "ALL_NOT_SCANNABLE"', display: 'release.bomScanState',        desc: 'string -- "NO_BOMS" (no BOM gathered at all), "ALL_SCANNABLE" (every gathered BOM is a scan input: scanned, or pending a scan that will come), "SOME_NOT_SCANNABLE" (some gathered BOMs carry the not-scannable marker, at least one does not), "ALL_NOT_SCANNABLE" (every gathered BOM carries the marker: the release is anchored with nothing to scan). Such a release still reads firstScanned true with zero findings, so a rule that needs a scan gates on this too, together with the precondition release.firstScanned == true (Wait for First Scan).' },
    { name: 'release.scannableBoms',       snippet: 'release.scannableBoms >= 1',                  display: 'release.scannableBoms',       desc: 'int -- gathered BOMs the scanner can read, scanned or still pending alike. Reads 0 while a release is being created, so a creation guard requiring one refuses creation at Assembled or later, as release.firstScanned == true does.' },
    { name: 'release.notScannableBoms',    snippet: 'release.notScannableBoms == 0',               display: 'release.notScannableBoms',    desc: 'int -- gathered BOMs carrying the not-scannable marker (no component the scanner could match)' },
    { name: 'release.notScannableReasons', snippet: '!("NO_COMPONENTS" in release.notScannableReasons)', display: 'release.notScannableReasons', desc: 'list&lt;string&gt; -- the distinct marker reasons: "NO_COMPONENTS" (no component rows at all), "ONLY_ROOT" (every component is the BOM\'s own root component), "ALL_TERMINAL" (every non-root component is enrichment-terminal), "NO_PURL_OR_CPE" (no component carries a pkg: or cpe: purl), "ALL_LEFT_OUT" (none of its components could be looked up: Dependency-Track failed on them, or they are known only by a CPE that names no product; the scan status names each with its reason). Empty when none. A NO_COMPONENTS marker can come from a parse that is still late: a rule that must not act on it adds the exclusion in the snippet.' },
    { name: 'release.componentsNotScanned',     snippet: 'release.componentsNotScanned == 0',     display: 'release.componentsNotScanned',     desc: 'int -- components that Dependency-Track is not sent, added up over the SBOMs of the release; for a product over its releases. The release still reads firstScanned true, and findings of these components can be missing from its counts. The scan status of each SBOM names them.' },
    { name: 'release.componentsPartlyLookedUp', snippet: 'release.componentsPartlyLookedUp == 0', display: 'release.componentsPartlyLookedUp', desc: 'int -- components that were sent to Dependency-Track without one of their CPEs or without their license as stated, added up in the same way. Any SBOM of the organization that adds a CPE to a package can raise it for every release with this package, of every team: a rule that requires 0 can begin to fail without a change of the release.' },
    { name: 'release.approvals',             snippet: 'release.approvals["<uuid>"]',   display: 'release.approvals["&lt;uuid&gt;"]', desc: 'string — "APPROVED" or "DISAPPROVED"' },
    { name: 'release.anyApproved',           snippet: 'release.anyApproved',           display: 'release.anyApproved',           desc: 'bool — true if any approval entry is APPROVED' },
    { name: 'release.anyDisapproved',        snippet: 'release.anyDisapproved',        display: 'release.anyDisapproved',        desc: 'bool — true if any approval entry is DISAPPROVED' },
    { name: 'approvals',                     snippet: 'approvals',                     display: 'approvals',                     desc: 'map&lt;string,string&gt; — top-level, keyed by approval entry UUID' },
    { name: 'release.component',             snippet: 'release.component',             display: 'release.component',             desc: 'string (UUID)' },
    // ─── release.dependencies ────────────────────────────────────────────────
    // One entry per parent release. Empty for a release with no dependencies,
    // which makes .all() vacuously true -- a rule that must not pass on an
    // empty list should say so with .exists().
    { name: 'release.dependencies',              snippet: 'release.dependencies',                                            display: 'release.dependencies',              desc: 'list — one entry per parent release (what this release was built from). Empty when there are none.' },
    { name: 'release.dependencies[].lifecycle',  snippet: 'release.dependencies.all(d, d.lifecycle == "READY_TO_SHIP")',     display: 'release.dependencies[].lifecycle',  desc: 'string — the dependency\'s lifecycle by name (PENDING, DRAFT, ASSEMBLED, READY_TO_SHIP, GENERAL_AVAILABILITY = Shipped, END_OF_*). Equality is exact: use it where one state is the rule, and the maturity rank where "at least this far" is.' },
    { name: 'release.dependencies[].maturity',   snippet: 'release.dependencies.all(d, d.maturity >= 3)',                    display: 'release.dependencies[].maturity',   desc: 'int — a rank over the dependency\'s LIFECYCLE, so a rule can say "at least this far" without listing lifecycles by hand: -1 Rejected/Cancelled, 0 Pending, 1 Draft, 2 Assembled, 3 Ready to Ship, 4 Shipped and every retirement lifecycle after it. Answers "how far has it got" and nothing else — a dependency at End of Life still scores 4, because it did ship.' },
    { name: 'release.dependencies[].supported',  snippet: 'release.dependencies.all(d, d.supported)',                        display: 'release.dependencies[].supported',  desc: 'bool — still something to build on. False at End of Support, End of Life, Rejected and Cancelled. The question the maturity rank cannot answer, so "Shipped and still supported" asks for both: d.maturity &gt;= 4 &amp;&amp; d.supported.' },
    { name: 'release.dependencies[].specification', snippet: 'release.dependencies.exists(d, d.specification == "TEST_PLAN")', display: 'release.dependencies[].specification', desc: 'string — the SPECIFICATION identifier of the dependency\'s component (e.g. "SRS", "TEST_PLAN"); empty for ordinary code' },
    { name: 'release.dependencies[].external',   snippet: 'release.dependencies.filter(d, !d.external)',                     display: 'release.dependencies[].external',   desc: 'bool — true for third-party dependencies, which are not yours to promote' },
    { name: 'release.dependencies[].version',    snippet: 'release.dependencies.exists(d, d.version == "1.2.3")',            display: 'release.dependencies[].version',    desc: 'string' },
    { name: 'release.dependencies[].componentName', snippet: 'release.dependencies.exists(d, d.componentName == "<name>")',  display: 'release.dependencies[].componentName', desc: 'string' },
    // ─── Agentic / signature scope ───────────────────────────────────────────
    // Both lists are empty when the release has no agentic provenance and / or
    // no SCEs; CEL macros like .exists / .all / .filter handle the empty case.
    { name: 'release.agentSessions',                 snippet: 'release.agentSessions',                                 display: 'release.agentSessions',           desc: 'list — one entry per distinct AgentSession touched by this release\'s commits. Empty for non-agentic releases.' },
    { name: 'release.agentSessions[].uuid',          snippet: 'release.agentSessions.exists(s, s.uuid == "<uuid>")',   display: 'release.agentSessions[].uuid',    desc: 'string — session UUID' },
    { name: 'release.agentSessions[].agent',         snippet: 'release.agentSessions.exists(s, s.agent == "<uuid>")',  display: 'release.agentSessions[].agent',   desc: 'string — root agent UUID' },
    { name: 'release.agentSessions[].agentName',     snippet: 'release.agentSessions.exists(s, s.agentName == "Claude Code")', display: 'release.agentSessions[].agentName', desc: 'string — display name (e.g. "Claude Code")' },
    { name: 'release.agentSessions[].status',        snippet: 'release.agentSessions.all(s, s.status == "CLOSED")',    display: 'release.agentSessions[].status',  desc: 'string — "OPEN" / "CLOSED"' },
    { name: 'release.agentSessions[].hasFailedPolicy',  snippet: 'release.agentSessions.exists(s, s.hasFailedPolicy)',  display: 'release.agentSessions[].hasFailedPolicy',  desc: 'bool — any session policy in FAILED state. Canonical gate for "reject release when agent policy failed".' },
    { name: 'release.agentSessions[].hasAwaitingPolicy', snippet: 'release.agentSessions.exists(s, s.hasAwaitingPolicy)', display: 'release.agentSessions[].hasAwaitingPolicy', desc: 'bool — any session policy still AWAITING' },
    { name: 'release.agentSessions[].failedPolicies',    snippet: 'release.agentSessions.exists(s, s.failedPolicies.size() > 0)', display: 'release.agentSessions[].failedPolicies', desc: 'list&lt;string&gt; — policy UUIDs currently in FAILED state on the session' },
    { name: 'release.agentSessions[].awaitingPolicies',  snippet: 'release.agentSessions.exists(s, s.awaitingPolicies.size() > 0)', display: 'release.agentSessions[].awaitingPolicies', desc: 'list&lt;string&gt; — policy UUIDs currently in AWAITING state' },
    { name: 'release.commits',                          snippet: 'release.commits',                                     display: 'release.commits',                  desc: 'list — one entry per SCE on the release (primary + multi-commit)' },
    { name: 'release.commits[].commit',                 snippet: 'release.commits.exists(c, c.commit == "<sha>")',      display: 'release.commits[].commit',         desc: 'string — full commit SHA' },
    { name: 'release.commits[].agent',                  snippet: 'release.commits.exists(c, c.agent == "<uuid>")',      display: 'release.commits[].agent',          desc: 'string — agent UUID resolved from ReARM-Agent trailer (empty for non-agentic commits)' },
    { name: 'release.commits[].agentSession',           snippet: 'release.commits.exists(c, c.agentSession != "")',     display: 'release.commits[].agentSession',   desc: 'string — session UUID resolved from ReARM-Agentic-Session trailer' },
    { name: 'release.commits[].signature.state',        snippet: 'release.commits.all(c, c.signature.state == "VERIFIED")', display: 'release.commits[].signature.state', desc: 'string — VERIFIED / INVALID_SIGNATURE / UNKNOWN_KEY / KEY_REVOKED / WRONG_SIGNER / PENDING / ERRORED / UNSIGNED' },
    { name: 'release.commits[].signature.format',       snippet: 'release.commits.exists(c, c.signature.format == "SSH")', display: 'release.commits[].signature.format', desc: 'string — "SSH", "GPG", "X509"' },
    { name: 'release.commits[].signature.signedByOwnerType', snippet: 'release.commits.all(c, c.signature.signedByOwnerType == "AGENT")', display: 'release.commits[].signature.signedByOwnerType', desc: 'string — "AGENT" / "COMMITTER" (which trust scope the matched key belongs to)' },
    { name: 'release.commits[].signature.keyFingerprint', snippet: 'release.commits.exists(c, c.signature.keyFingerprint == "SHA256:...")', display: 'release.commits[].signature.keyFingerprint', desc: 'string — fingerprint of the matched enrolled key' },
    { name: 'release.commits[].attribution.state',      snippet: 'release.commits.exists(c, c.attribution.state == "REJECTED")',  display: 'release.commits[].attribution.state',      desc: 'string — UNATTRIBUTED / RESOLVED / REJECTED. Set on the SCE by the agent-trailer resolver; REJECTED means trailers were present but the claim could not be resolved (unknown agent, unknown session, malformed clientSessionId, cross-org, etc.).' },
    { name: 'release.commits[].attribution.resolved',   snippet: 'release.commits.all(c, c.attribution.resolved || c.attribution.state == "UNATTRIBUTED")', display: 'release.commits[].attribution.resolved',   desc: 'bool — true iff state == RESOLVED' },
    { name: 'release.commits[].attribution.rejected',   snippet: 'release.commits.exists(c, c.attribution.rejected)',             display: 'release.commits[].attribution.rejected',   desc: 'bool — true iff state == REJECTED' },
    { name: 'release.commits[].attribution.reason',     snippet: 'release.commits.exists(c, c.attribution.reason != "")',         display: 'release.commits[].attribution.reason',     desc: 'string — free-form rejection reason; empty when RESOLVED / UNATTRIBUTED' },
    // ─── release.headCommit ──────────────────────────────────────────────────
    // Single rich-shape commit map for the release's primary SCE — the
    // merge/squash commit on a BASE-branch build, the latest push on a
    // feature-branch build. Same field shape as release.commits[] items.
    // Use this when the gate is on "the commit that triggered the release",
    // not on every transitive ancestor.
    { name: 'release.headCommit',                       snippet: 'release.headCommit',                                                                  display: 'release.headCommit',                       desc: 'map — the release\'s primary SCE in the same rich shape used by release.commits[] items. Null when no sourceCodeEntry is attached.' },
    { name: 'release.headCommit.commit',                snippet: 'release.headCommit.commit == "<sha>"',                                                display: 'release.headCommit.commit',                desc: 'string — full commit SHA' },
    { name: 'release.headCommit.commitEmail',           snippet: 'release.headCommit.commitEmail == "<email>"',                                         display: 'release.headCommit.commitEmail',           desc: 'string — lowercased author email' },
    { name: 'release.headCommit.agent',                 snippet: 'release.headCommit.agent == ""',                                                      display: 'release.headCommit.agent',                 desc: 'string — agent UUID resolved from ReARM-Agent trailer; empty for non-agentic commits' },
    { name: 'release.headCommit.signature.state',       snippet: 'release.headCommit.signature.state == "VERIFIED"',                                    display: 'release.headCommit.signature.state',       desc: 'string — VERIFIED / INVALID_SIGNATURE / UNKNOWN_KEY / KEY_REVOKED / WRONG_SIGNER / PENDING / ERRORED / UNSIGNED' },
    { name: 'release.headCommit.signature.signedByOwnerType', snippet: 'release.headCommit.signature.signedByOwnerType == "COMMITTER"',                  display: 'release.headCommit.signature.signedByOwnerType', desc: 'string — "AGENT" / "COMMITTER"' },
    { name: 'release.headCommit.attribution.state',     snippet: 'release.headCommit.attribution.state == "RESOLVED"',                                  display: 'release.headCommit.attribution.state',     desc: 'string — UNATTRIBUTED / RESOLVED / REJECTED' }
]

const baseExampleDocs: string[] = [
    'release.lifecycle == "ASSEMBLED"',
    'release.lifecycle == "GENERAL_AVAILABILITY" && release.criticalVulns == 0',
    'release.approvals["3fa85f64-5717-4562-b3fc-2c963f66afa6"] == "APPROVED"',
    'release.branchType in ["RELEASE", "HOTFIX"] && release.firstScanned == true && release.securityViolations == 0',
    'release.bomScanState == "ALL_NOT_SCANNABLE"',
    'release.scannableBoms >= 1',
    'release.firstScanned == true && release.scannableBoms >= 1 && release.componentsNotScanned == 0 && release.criticalVulns == 0',
    'release.bomScanState == "ALL_NOT_SCANNABLE" && !("NO_COMPONENTS" in release.notScannableReasons)',
    'release.lifecycle in ["DRAFT","ASSEMBLED","READY_TO_SHIP"] && release.anyDisapproved',
    'approvals.exists(k, approvals[k] == "DISAPPROVED")',
    'approvals.all(k, approvals[k] == "APPROVED")',
    'approvals.filter(k, approvals[k] == "APPROVED").size() >= 3',
    'release.agentSessions.exists(s, s.hasFailedPolicy)',
    'release.agentSessions.all(s, s.status == "CLOSED")',
    'release.commits.all(c, c.signature.state == "VERIFIED")',
    'release.commits.exists(c, c.agent != "") && release.commits.all(c, c.signature.signedByOwnerType == "AGENT")',
    'release.commits.exists(c, c.attribution.state == "REJECTED")',
    'release.branchType == "BASE" && release.headCommit.signature.state == "VERIFIED" && release.headCommit.signature.signedByOwnerType == "COMMITTER" && release.headCommit.agent == ""'
]

const variableDocs = computed<VariableDoc[]>(() => [...props.extraVariableDocs, ...baseVariableDocs])
const exampleDocs = computed<string[]>(() => [...props.extraExampleDocs, ...baseExampleDocs])

function insertSnippet(snippet: string) {
    const current = (celText.value || '').trim()
    const next = current ? `${current} && ${snippet}` : snippet
    mode.value = 'cel'
    onCelInput(next)
}

// ─── State ───────────────────────────────────────────────────────────────────

const mode = ref<'builder' | 'cel'>(props.celOnly ? 'cel' : 'builder')
const builderState = reactive<BuilderState>({ topOperator: 'AND', groups: [] })
const celText = ref('')
const canParseCurrentCel = ref(true)
const internalChange = ref(false)

const issues = computed((): string[] => mode.value === 'builder' ? builderIssues(builderState) : [])
// What Save will store, shown under the builder so nobody has to switch modes to find out.
const compiledCel = computed((): string | null => compile(builderState))
watch(issues, (val) => emit('update:issues', val), { immediate: true })

// ─── Builder helpers ──────────────────────────────────────────────────────────

function createDefaultCondition(type: ConditionType): Condition {
    switch (type) {
    case 'LIFECYCLE':      return { type: 'LIFECYCLE', lifecycles: [] }
    case 'BRANCH_TYPE':   return { type: 'BRANCH_TYPE', branchTypes: [] }
    case 'APPROVAL_ENTRY': return { type: 'APPROVAL_ENTRY', approvalEntry: '', approvalState: 'APPROVED' }
    case 'ANY_APPROVAL':   return { type: 'ANY_APPROVAL', approvalState: 'DISAPPROVED' }
    case 'METRICS':        return { type: 'METRICS', metricField: 'criticalVulns', operator: '==', value: 0 }
    case 'FIRST_SCANNED':  return { type: 'FIRST_SCANNED', present: true }
    case 'BOM_SCAN_STATE': return { type: 'BOM_SCAN_STATE', operator: '==', state: 'ALL_NOT_SCANNABLE' }
    }
}

function changeConditionType(group: ConditionGroup, index: number, newType: ConditionType) {
    group.conditions.splice(index, 1, createDefaultCondition(newType))
}

function addCondition(group: ConditionGroup) {
    group.conditions.push(createDefaultCondition('LIFECYCLE'))
}

// Task 1: surface the implicit firstScanned prerequisite. Metrics
// variables resolve to 0 on unscanned releases, so a rule like
// `criticalVulns > 0` silently passes before scanning completes —
// bad gate. We warn when METRICS appears in the builder state
// without firstScanned protection from either the main CEL or the
// rule's precondition. Substring match on the precondition string is
// the cheap detection — false positives (e.g. `!firstScanned`) are
// rare enough that a noisy warning is fine.
//
// suppressFirstScannedWarning lets the precondition's own builder
// mount skip this loop — without it the precondition builder would
// warn about its own contents while trying to be the fix.
const hasMetricsWithoutFirstScanned = computed((): boolean => {
    if (props.suppressFirstScannedWarning) return false
    let hasMetrics = false
    let hasFirstScannedInMainCel = false
    for (const g of builderState.groups) {
        for (const c of g.conditions) {
            if (c.type === 'METRICS') hasMetrics = true
            if (c.type === 'FIRST_SCANNED') hasFirstScannedInMainCel = true
        }
    }
    if (!hasMetrics) return false
    if (hasFirstScannedInMainCel) return false
    const pre = props.preconditionCelExpression || ''
    if (pre.includes('firstScanned')) return false
    return true
})

// Suggested precondition CEL fragment that the parent receives when
// the user clicks "Enable Wait for First Scan". Single source of truth
// so the emit and any future docs render the same string.
const FIRST_SCANNED_PRECONDITION = 'release.firstScanned == true'

// Compose the new precondition. If the existing one is empty, set the
// fragment as-is. If it already gates on firstScanned, no-op (defensive
// — the warning suppresses itself when firstScanned is present in the
// precondition so this branch shouldn't fire in practice). Otherwise
// AND the existing CEL with the fragment, wrapping the existing in
// parens to keep precedence intact when the user already wrote a
// boolean OR at the top of their precondition.
function enableFirstScannedGuard () {
    const existing = (props.preconditionCelExpression || '').trim()
    if (!existing) {
        emit('set-precondition', FIRST_SCANNED_PRECONDITION)
        return
    }
    if (existing.includes('firstScanned')) return
    emit('set-precondition', `(${existing}) && ${FIRST_SCANNED_PRECONDITION}`)
}

function removeCondition(group: ConditionGroup, index: number) {
    group.conditions.splice(index, 1)
}

function addGroup() {
    builderState.groups.push({ operator: 'AND', conditions: [createDefaultCondition('LIFECYCLE')] })
}

function removeGroup(index: number) {
    builderState.groups.splice(index, 1)
}

// ─── Mode toggle ──────────────────────────────────────────────────────────────

function switchMode(newMode: 'builder' | 'cel') {
    if (newMode === 'cel' && mode.value === 'builder') {
        const cel = compile(builderState)
        // Nothing to show for an incomplete clause; the issues alert names it. Stay put.
        if (cel === null) return
        celText.value = cel
        mode.value = 'cel'
        return
    }
    if (newMode === 'builder' && mode.value === 'cel') {
        const parsed = parseCelToBuilder(celText.value)
        if (parsed) {
            Object.assign(builderState, { topOperator: parsed.topOperator })
            builderState.groups.splice(0, builderState.groups.length, ...parsed.groups)
            canParseCurrentCel.value = true
            mode.value = 'builder'
        } else {
            // Stay in CEL mode; the note under the textarea says why.
            canParseCurrentCel.value = false
        }
        return
    }
    mode.value = newMode
}

// ─── CEL textarea input ───────────────────────────────────────────────────────

function onCelInput(val: string) {
    celText.value = val
    canParseCurrentCel.value = !val || parseCelToBuilder(val) !== null
    internalChange.value = true
    emit('update:modelValue', val)
    nextTick(() => { internalChange.value = false })
}

// ─── Builder state → emit ─────────────────────────────────────────────────────

watch(
    builderState,
    () => {
        if (mode.value !== 'builder') return
        const cel = compile(builderState)
        if (cel === null) return
        celText.value = cel
        internalChange.value = true
        emit('update:modelValue', cel)
        nextTick(() => { internalChange.value = false })
    },
    { deep: true }
)

// ─── Initialise from parent modelValue ───────────────────────────────────────

watch(
    () => props.modelValue,
    (val) => {
        if (internalChange.value) return
        const text = val ?? ''
        celText.value = text
        const parsed = parseCelToBuilder(text)
        if (parsed) {
            Object.assign(builderState, { topOperator: parsed.topOperator })
            builderState.groups.splice(0, builderState.groups.length, ...parsed.groups)
            canParseCurrentCel.value = true
        } else {
            canParseCurrentCel.value = false
            mode.value = 'cel'
        }
    },
    { immediate: true }
)
</script>
