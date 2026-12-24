<template>
    <div class="release-submissions-panel">
        <div v-if="loadError" class="text-danger">
            <span data-testid="submissions-load-error">{{ loadError }}</span>
            <n-button size="tiny" style="margin-left: 8px;" data-testid="submissions-retry" @click="read">Retry</n-button>
        </div>
        <p v-else-if="loaded && !heads.length && !drafts.length" data-testid="submissions-empty" class="text-muted">No submission of this release yet</p>

        <div v-for="k in kindList" :key="k" class="submission-kind" :data-testid="'submission-kind-' + k">
            <div :data-testid="'submission-head-' + k" class="submission-head">
                <strong>{{ packageKindLabel(k) }}</strong>
                <template v-if="headOf(k)">
                    <n-tag size="small" :type="submissionStateTagType(headOf(k).state)" data-testid="submission-state"
                        style="margin-left: 8px;">{{ submissionStateText(headOf(k)) }}</n-tag>
                    <span style="margin-left: 8px;">v{{ headOf(k).latestVersion }}</span>
                    <span class="text-muted" style="margin-left: 8px;">
                        {{ submissionLastActWord(headOf(k)) }} on {{ submissionDateText(headOf(k).lastActDate) }}
                        by <span data-testid="submission-actor" :title="headOf(k).lastActBy ?? ''">{{
                            submissionActorText(headOf(k).lastActByName, headOf(k).lastActBy) }}</span>
                    </span>
                    <div v-if="submissionSentLine(headOf(k))" data-testid="submission-sent-line" class="submission-sent-line">
                        {{ submissionSentLine(headOf(k)) }}
                    </div>
                    <div v-if="submissionStateNote(headOf(k))" class="submission-withdrawn">
                        {{ submissionStateNote(headOf(k))?.lead }}
                        <span data-testid="submission-withdraw-reason" style="white-space: pre-wrap;">{{ submissionStateNote(headOf(k))?.reason }}</span>
                    </div>
                </template>
                <span v-else class="text-muted" style="margin-left: 8px;">No submission</span>
                <!-- FDAW-240: a plain flex row, not n-space, for the reason of FDAW-172 T-1: its v-if buttons change in place
                     after Finalize, Discard, Record as sent and Cancel. -->
                <div v-if="isWritable" class="submission-actions" data-testid="submission-actions">
                    <n-button v-if="!draftOf(k)" size="tiny" data-testid="draft-start" :loading="acts.busy.value"
                        :disabled="acts.busy.value || !canCreate" :title="canCreate ? '' : CREATE_LIFECYCLE_REASON"
                        @click="startDraft(k)">Start draft</n-button>
                    <n-button v-if="submissionSentActs(headOf(k)).recordSent" size="tiny" type="primary" data-testid="submission-record-sent"
                        :disabled="acts.busy.value" @click="openRecordSentForm(k)">Record as sent</n-button>
                    <n-button v-if="headOf(k)?.state === 'FINAL'" size="tiny" type="error" data-testid="submission-cancel"
                        :title="submissionCancelHint(headOf(k))" :disabled="acts.busy.value" @click="acts.cancel(headOf(k), actNames)">{{ submissionCancelLabel(headOf(k)) }}</n-button>
                    <template v-if="submissionSentActs(headOf(k)).sentActs">
                        <n-button size="tiny" data-testid="submission-add-fda-number" :disabled="acts.busy.value"
                            @click="acts.addFdaNumber(headOf(k))">{{ fdaNumberActLabel(headOf(k)) }}</n-button>
                        <n-button size="tiny" data-testid="submission-add-timeline" :disabled="acts.busy.value"
                            @click="openTimelineForm(k)">Add timeline entry</n-button>
                        <n-dropdown trigger="click" :options="MORE_OPTIONS" :disabled="acts.busy.value" @select="(key: string) => moreSelected(k, key)">
                            <n-button size="tiny" data-testid="submission-more" :disabled="acts.busy.value">More</n-button>
                        </n-dropdown>
                    </template>
                    <n-button v-if="shareState(k).shown" size="tiny" data-testid="submission-share"
                        :disabled="shareState(k).disabled" :title="shareState(k).title" @click="share(k)">{{ TEA_SHARE_BUTTON }}</n-button>
                </div>
            </div>
            <!-- The draft of this kind's next version (FDAW-32 3.6): one card per kind, under its head. -->
            <SubmissionDraftCard v-if="draftOf(k)" :draft="draftOf(k)" :second-confirmer="secondConfirmer" :is-writable="isWritable"
                :can-write-org="canWriteOrg" :can-write-finding-analysis="canWriteFindingAnalysis" :busy="acts.busy.value" :still-running="stillRunning(draftOf(k))" :names="actNames" :current-user="currentUser"
                :lifecycle="lifecycle" :head="headOf(k)" @rebuild="acts.rebuild(draftOf(k))" @discard="acts.discard(draftOf(k), actNames)"
                @confirm="acts.confirm(draftOf(k), actNames)" @return="acts.returnToEditing(draftOf(k), actNames)"
                @finalize="finalizeOf(k)" @refresh="read" @fix="(verb: string, keys?: string[], truncated?: boolean, rule?: string) => fix(k, verb, keys, truncated, rule)"
                :cover-summary-editable="needsNarrative(k)" @edit-reason="openReasonForm(k)"
                @edit-documentation-level="openDocumentationLevelForm(k)" />
            <!-- The regulatory story of the head (FDAW-10 3.7): its sent, number, timeline, amend, supersede,
                 withdraw and cancel acts by their day, from the acts' snapshots only. -->
            <div v-if="timelineOf(k).length" class="submission-timeline" :data-testid="'submission-timeline-' + k">
                <div class="submission-latest-heading">Timeline</div>
                <p class="text-muted" data-testid="submission-timeline-note">{{ timelineNoteOf(k) }}</p>
                <div v-for="line in timelineOf(k)" :key="line.key" class="submission-timeline-line"
                    :class="{ 'submission-timeline-activity': line.activity }"
                    :data-testid="line.activity ? 'submission-timeline-activity' : 'submission-timeline-line'">
                    {{ line.when }} &middot; {{ line.label }}<template v-if="line.details">: <span style="white-space: pre-wrap;">{{
                        line.details }}</span></template><template v-if="line.by"> by <span data-testid="submission-actor"
                        :title="line.actor ?? ''">{{ line.by }}</span></template>
                </div>
            </div>
            <!-- The selected version's parts, attached documents, downloads and manifest in the open (task FDAW-4, B13;
                 FDAW-24 3.4): the version switcher picks it, the package URL names it, else the
                 newest; a Finalize moves it, and the URL, to the new version. -->
            <div v-if="shownVersionOf(k)" class="submission-latest" :data-testid="'submission-latest-' + k">
                <div class="submission-version-switch">
                    <span class="submission-latest-heading">Version</span>
                    <n-select size="small" class="submission-version-select" :data-testid="'submission-version-select-' + k"
                        :options="submissionVersionOptions(headOf(k))" :value="shownVersionOf(k).version"
                        :consistent-menu-width="false" @update:value="(n: number) => pickVersion(k, n)" />
                </div>
                <p v-if="submissionNewerVersionText(headOf(k), shownVersionOf(k).version)" class="text-muted"
                    :data-testid="'submission-newer-version-' + k">
                    {{ submissionNewerVersionText(headOf(k), shownVersionOf(k).version) }}
                    <n-button text type="primary" size="tiny" :data-testid="'submission-show-newest-' + k"
                        @click="pickVersion(k, latestOf(k).version)">Show v{{ latestOf(k).version }}</n-button>
                </p>
                <VersionDetail :kind="k" :version="shownVersionOf(k)" />
            </div>
            <n-data-table v-if="headOf(k)" :data-testid="'submission-versions-' + k" :columns="versionColumns(k)"
                :data="versionRows(k)" :row-key="versionKey" :pagination="false" :bordered="false" size="small" />
        </div>

        <!-- The re-run of a version's check (FDAW-16 3.9a): the stored and the fresh engine report side by side. -->
        <SubmissionCheckRerunDialog v-if="rerunOf" :show="rerunOf !== null" :submission="rerunOf.submission"
            :version="rerunOf.version" @update:show="(v: boolean) => { if (!v) rerunOf = null }" />

        <!-- The assessment narrative a package of a NARRATIVE kind carries, written before the Start form opens
             (FDAW-32 3.6); the form follows the write. The organization default is a starting point only, never
             a choice a package is finalized on (FDAW-16 3.8, F-2). -->
        <n-modal :show="pending !== null" preset="card" title="Cover summary" style="max-width: 720px"
            data-testid="narrative-prompt" :mask-closable="!narrativeSaving" @update:show="(v: boolean) => { if (!v) closePrompt() }">
            <div v-if="pending" data-testid="narrative-form">
                <p class="text-muted">
                    The {{ packageKindLabel(pending.kind) }} package carries the release's cover summary.
                </p>
                <n-space vertical>
                    <div>
                        <div class="narrative-heading">{{ ORG_NARRATIVE_HEADING }}</div>
                        <div v-if="hasOrgNarrative" data-testid="narrative-org-default" class="narrative-org-default">{{ orgNarrative }}</div>
                        <span v-else data-testid="narrative-no-org-default" class="text-muted">{{ NO_ORG_NARRATIVE }}</span>
                        <div data-testid="narrative-org-default-where" class="text-muted narrative-line">
                            <template v-if="canWriteOrg && orgNarrativeSettingsHref(orgUuid)">{{ ORG_NARRATIVE_WHERE_LEAD }}<a
                                data-testid="narrative-org-default-link" :href="orgNarrativeSettingsHref(orgUuid) ?? undefined" target="_blank"
                                rel="noopener">{{ ORG_NARRATIVE_WHERE_LINK }}</a>.</template>
                            <template v-else>{{ ORG_NARRATIVE_WHERE_ADMIN }}</template>
                        </div>
                    </div>
                    <div>
                        <div class="narrative-heading">Cover summary for this release</div>
                        <n-input data-testid="narrative-text" v-model:value="narrativeText" type="textarea" :rows="5"
                            :maxlength="FDA_PROSE_MAX_LENGTH" show-count :disabled="narrativeSaving"
                            @update:value="narrativeSaveError = null" />
                        <div data-testid="narrative-release-scope" class="text-muted narrative-line">{{ NARRATIVE_RELEASE_SCOPE }}</div>
                    </div>
                </n-space>
                <div v-if="narrativeProblem" data-testid="narrative-problem" class="text-muted narrative-line">{{ narrativeProblem }}</div>
                <n-alert v-if="narrativeSaveError" data-testid="narrative-save-error" type="error" :show-icon="true" class="narrative-line">
                    {{ narrativeSaveError }}
                </n-alert>
                <!-- FDAW-173 3.3: from the draft card, the release's own text is edited and the draft then needs a Rebuild -->
                <div v-if="pending.act === 'edit'" data-testid="narrative-edit-rebuild" class="text-muted narrative-line">{{ NARRATIVE_EDIT_REBUILD }}</div>
            </div>
            <template #footer>
                <n-space justify="end">
                    <n-button data-testid="narrative-cancel" :disabled="narrativeSaving" @click="closePrompt">Cancel</n-button>
                    <n-button data-testid="narrative-confirm" type="primary" :loading="narrativeSaving"
                        :disabled="Boolean(narrativeProblem) || narrativeSaving" @click="confirmPrompt">{{ pending?.act === 'edit' ? 'Save' : 'Continue' }}</n-button>
                </n-space>
            </template>
        </n-modal>

        <!-- Edit documentation level (FDAW-230 3.7): set or clear the draft's FDA documentation level while it is Editing, at
             the revision read when the modal opened; a refusal stays here with the server's sentence. Plain flex divs, no
             n-space (FDAW-240: a conditional child of n-space breaks its wrappers). -->
        <n-modal :show="levelForm !== null" preset="card" title="Edit documentation level" style="max-width: 640px"
            data-testid="documentation-level-modal" :mask-closable="!acts.busy.value"
            @update:show="(v: boolean) => { if (!v) closeDocumentationLevelForm() }">
            <div v-if="levelForm" class="draft-reason-edit-fields" data-testid="documentation-level-form">
                <n-radio-group data-testid="documentation-level-choice" v-model:value="levelFields.choice" name="documentation-level"
                    @update:value="levelError = null">
                    <div class="documentation-level-options">
                        <n-radio v-for="o in DOCUMENTATION_LEVEL_CHOICES" :key="o.key" :value="o.value" :label="o.label"
                            :data-testid="'documentation-level-option-' + o.key" />
                    </div>
                </n-radio-group>
                <div data-testid="documentation-level-help" class="text-muted">{{ DOCUMENTATION_LEVEL_HELP }}</div>
                <n-alert v-if="levelError" data-testid="documentation-level-error" type="error" :show-icon="true">{{ levelError }}</n-alert>
            </div>
            <template #footer>
                <div class="documentation-level-footer">
                    <n-button data-testid="documentation-level-cancel" :disabled="acts.busy.value" @click="closeDocumentationLevelForm">Cancel</n-button>
                    <n-button data-testid="documentation-level-save" type="primary" :loading="acts.busy.value"
                        :disabled="acts.busy.value" @click="confirmDocumentationLevelForm">Save</n-button>
                </div>
            </template>
        </n-modal>

        <!-- Change reason (FDAW-173 3.3): the draft's reason category and text while it is Editing, at the revision read
             when the modal opened; a refusal stays here with the server's sentence. -->
        <n-modal :show="reasonForm !== null" preset="card" title="Change reason" style="max-width: 640px" data-testid="draft-reason-modal"
            :mask-closable="!acts.busy.value" @update:show="(v: boolean) => { if (!v) closeReasonForm() }">
            <div v-if="reasonForm" data-testid="draft-reason-form">
                <!-- FDAW-172 3.3 (FDAW-173 merged first): the same labels as the Start draft form. A plain flex column, not
                     n-space, for the reason of T-1: the problem line and the error alert can change in one update. -->
                <n-form label-placement="top" :show-feedback="false">
                    <div class="draft-reason-edit-fields" data-testid="draft-reason-edit-fields">
                        <n-form-item :label="DRAFT_REASON_LABEL">
                            <n-select v-if="reasonFields.hasHead || !reasonFields.reasonCategory" data-testid="draft-reason-edit-category" v-model:value="reasonFields.reasonCategory" :options="reasonFields.reasonOptions"
                                :placeholder="DRAFT_REASON_LABEL" />
                            <div v-else data-testid="draft-reason-edit-category-fixed" class="draft-reason-fixed">
                                <div data-testid="draft-reason-edit-category-value">{{ labelOf(NEW_VERSION_REASON_LABELS, reasonFields.reasonCategory) }}</div>
                                <div class="text-muted">{{ REASON_FIXED_EDIT_NOTE }}</div>
                            </div>
                        </n-form-item>
                        <n-form-item :label="DRAFT_REASON_TEXT_LABEL">
                            <n-input data-testid="draft-reason-edit-text" v-model:value="reasonFields.reasonText" type="textarea" :rows="3"
                                :maxlength="SUBMISSION_REASON_MAX" show-count :placeholder="DRAFT_REASON_TEXT_LABEL" @update:value="reasonError = null" />
                        </n-form-item>
                        <div v-if="reasonProblem" data-testid="draft-reason-edit-problem" class="text-muted">{{ reasonProblem }}</div>
                        <n-alert v-if="reasonError" data-testid="draft-reason-edit-error" type="error" :show-icon="true">{{ reasonError }}</n-alert>
                    </div>
                </n-form>
            </div>
            <template #footer>
                <n-space justify="end">
                    <n-button data-testid="draft-reason-edit-cancel" :disabled="acts.busy.value" @click="closeReasonForm">Cancel</n-button>
                    <n-button data-testid="draft-reason-edit-save" type="primary" :loading="acts.busy.value"
                        :disabled="Boolean(reasonProblem) || acts.busy.value" @click="confirmReasonForm">Save</n-button>
                </n-space>
            </template>
        </n-modal>

        <!-- The Start form (FDAW-32 3.6): the reason and an optional replaced version; opening it sends nothing. -->
        <n-modal :show="startForm !== null" preset="card" title="Start draft" style="max-width: 640px" data-testid="draft-start-modal"
            :mask-closable="!acts.busy.value" @update:show="(v: boolean) => { if (!v) closeStartForm() }">
            <div v-if="startForm" data-testid="draft-start-form">
                <!-- FDAW-172 3.3 (ux.md T3): the fields carry labels, not only placeholders -->
                <n-form label-placement="top" :show-feedback="false">
                    <div class="draft-start-fields" data-testid="draft-start-fields">
                        <n-form-item :label="DRAFT_REASON_LABEL">
                            <n-select v-if="startFields.hasHead || !startFields.reasonCategory" data-testid="draft-reason-category" v-model:value="startFields.reasonCategory" :options="startFields.reasonOptions"
                                :placeholder="DRAFT_REASON_LABEL" />
                            <div v-else data-testid="draft-reason-category-fixed" class="draft-reason-fixed">
                                <div data-testid="draft-reason-category-value">{{ labelOf(NEW_VERSION_REASON_LABELS, startFields.reasonCategory) }}</div>
                                <div class="text-muted">{{ REASON_FIXED_START_NOTE }}</div>
                            </div>
                        </n-form-item>
                        <n-form-item :label="DRAFT_REASON_TEXT_LABEL">
                            <n-input data-testid="draft-reason-text" v-model:value="startFields.reasonText" type="textarea" :rows="3"
                                :maxlength="SUBMISSION_REASON_MAX" show-count :placeholder="DRAFT_REASON_TEXT_LABEL" />
                        </n-form-item>
                        <n-form-item v-if="startFields.replacesOptions !== null" label="Replaces (optional)">
                            <n-select data-testid="draft-replaces" v-model:value="startFields.replaces"
                                :options="startFields.replacesOptions" clearable placeholder="Replaces (optional)" />
                        </n-form-item>
                        <span v-else-if="startFields.replacesError" data-testid="draft-replaces-error" class="text-muted">{{ REPLACES_UNREAD }}</span>
                        <div v-if="startProblem" data-testid="draft-start-problem" class="text-muted">{{ startProblem }}</div>
                    </div>
                </n-form>
            </div>
            <template #footer>
                <n-space justify="end">
                    <n-button data-testid="draft-start-cancel" :disabled="acts.busy.value" @click="closeStartForm">Cancel</n-button>
                    <n-button data-testid="draft-start-confirm" type="primary" :loading="acts.busy.value"
                        :disabled="Boolean(startProblem) || acts.busy.value" @click="confirmStartForm">Start draft</n-button>
                </n-space>
            </template>
        </n-modal>

        <!-- Record as sent (FDAW-10 3.7): the version shown, the sent date, the submission type and an optional FDA number. -->
        <n-modal :show="recordSentForm !== null" preset="card" title="Record as sent" style="max-width: 560px" data-testid="submission-record-sent-modal"
            :mask-closable="!acts.busy.value" @update:show="(v: boolean) => { if (!v) closeSentForms() }">
            <div v-if="recordSentForm" data-testid="submission-record-sent-form">
                <p class="text-muted">Records v{{ recordSentForm.head?.latestVersion }} as sent to FDA.</p>
                <!-- FDAW-172 3.3: labelled fields; the type's help line, and a link to FDA's page once a type is chosen.
                     T-1 (tester run 1): a plain flex column, not n-space: NSpace keys every item wrapper 1, so the link
                     appearing while the problem line went duplicated the FDA number field. -->
                <n-form label-placement="top" :show-feedback="false">
                    <div class="record-sent-fields" data-testid="record-sent-fields">
                        <n-form-item label="Sent date">
                            <n-date-picker data-testid="record-sent-date" v-model:formatted-value="sentFields.sentDate" type="date"
                                value-format="yyyy-MM-dd" placeholder="Sent date" @update:formatted-value="recordSentShown = true" />
                        </n-form-item>
                        <n-form-item label="Submission type">
                            <n-select data-testid="record-sent-type" v-model:value="sentFields.submissionType" :options="FDA_TYPE_OPTIONS"
                                placeholder="Submission type" @update:value="recordSentShown = true" @blur="recordSentShown = true" />
                        </n-form-item>
                        <div data-testid="record-sent-type-help" class="text-muted">{{ RECORD_SENT_TYPE_HELP }}</div>
                        <a v-if="recordSentTypeHelp" data-testid="record-sent-type-link" :href="recordSentTypeHelp.url" target="_blank"
                            rel="noopener noreferrer">{{ recordSentTypeHelp.text }}</a>
                        <n-form-item label="FDA number (optional)">
                            <n-input data-testid="record-sent-number" v-model:value="sentFields.fdaNumber" :maxlength="SUBMISSION_FDA_NUMBER_MAX"
                                placeholder="FDA number (optional)" @update:value="recordSentShown = true" />
                        </n-form-item>
                        <div v-if="recordSentNumberHelp(recordSentForm.head)" data-testid="record-sent-number-help" class="text-muted">{{ recordSentNumberHelp(recordSentForm.head) }}</div>
                        <div v-if="recordSentShownError" data-testid="record-sent-problem" class="text-muted" role="alert">{{ recordSentShownError }}</div>
                    </div>
                </n-form>
                <div data-testid="submission-record-sent-what-happens" class="record-sent-what-happens">
                    <div class="narrative-heading">{{ RECORD_SENT_WHAT_HAPPENS_HEADING }}</div>
                    <div v-for="(line, i) in recordSentConsequences(recordSentForm.head)" :key="i"
                        data-testid="submission-record-sent-what-happens-line" class="text-muted">{{ line }}</div>
                </div>
            </div>
            <template #footer>
                <n-space justify="end">
                    <n-button data-testid="record-sent-cancel" :disabled="acts.busy.value" @click="closeSentForms">Cancel</n-button>
                    <n-button data-testid="record-sent-confirm" type="primary" :loading="acts.busy.value"
                        :disabled="acts.busy.value" @click="confirmRecordSent">Record as sent</n-button>
                </n-space>
            </template>
        </n-modal>

        <!-- Add timeline entry (FDAW-10 3.7): the kind, the date, FDA's decision for a decision entry only, an optional note. -->
        <n-modal :show="timelineForm !== null" preset="card" title="Add timeline entry" style="max-width: 560px" data-testid="submission-timeline-modal"
            :mask-closable="!acts.busy.value" @update:show="(v: boolean) => { if (!v) closeSentForms() }">
            <div v-if="timelineForm" data-testid="submission-timeline-form">
                <div class="timeline-fields" data-testid="timeline-fields">
                    <n-select data-testid="timeline-kind" v-model:value="timelineForm.form.entryKind" :options="TIMELINE_KIND_OPTIONS"
                        placeholder="Entry" />
                    <n-date-picker data-testid="timeline-date" v-model:formatted-value="timelineForm.form.entryDate" type="date"
                        value-format="yyyy-MM-dd" placeholder="Entry date" />
                    <n-select v-if="timelineForm.form.entryKind === 'DECISION'" data-testid="timeline-decision"
                        v-model:value="timelineForm.form.decision" :options="DECISION_OPTIONS" placeholder="Decision" />
                    <n-input data-testid="timeline-note" v-model:value="timelineForm.form.note" type="textarea" :rows="3"
                        :maxlength="SUBMISSION_REASON_MAX" show-count placeholder="Note (optional)" />
                    <div v-if="timelineError" data-testid="timeline-problem" class="text-muted">{{ timelineError }}</div>
                </div>
            </div>
            <template #footer>
                <n-space justify="end">
                    <n-button data-testid="timeline-cancel" :disabled="acts.busy.value" @click="closeSentForms">Cancel</n-button>
                    <n-button data-testid="timeline-confirm" type="primary" :loading="acts.busy.value"
                        :disabled="Boolean(timelineError) || acts.busy.value" @click="confirmTimeline">Add entry</n-button>
                </n-space>
            </template>
        </n-modal>

        <!-- Withdraw (FDAW-10 3.7): the Sent version, the withdrawal date and a required reason. -->
        <n-modal :show="withdrawForm !== null" preset="card" title="Withdraw at FDA" style="max-width: 560px" data-testid="submission-withdraw-modal"
            :mask-closable="!acts.busy.value" @update:show="(v: boolean) => { if (!v) closeSentForms() }">
            <div v-if="withdrawForm" data-testid="submission-withdraw-form">
                <p class="text-muted">Withdraws the Sent version v{{ withdrawForm.head?.currentSentVersion }} at FDA.</p>
                <div class="withdraw-fields" data-testid="withdraw-fields">
                    <n-date-picker data-testid="withdraw-date" v-model:formatted-value="withdrawForm.form.withdrawnDate" type="date"
                        value-format="yyyy-MM-dd" placeholder="Withdrawal date" />
                    <n-input data-testid="withdraw-reason" v-model:value="withdrawForm.form.reason" type="textarea" :rows="3"
                        :maxlength="SUBMISSION_REASON_MAX" show-count placeholder="Reason (required)" />
                    <div v-if="withdrawError" data-testid="withdraw-problem" class="text-muted">{{ withdrawError }}</div>
                </div>
            </div>
            <template #footer>
                <n-space justify="end">
                    <n-button data-testid="withdraw-cancel" :disabled="acts.busy.value" @click="closeSentForms">Cancel</n-button>
                    <n-button data-testid="withdraw-confirm" type="error" :loading="acts.busy.value"
                        :disabled="Boolean(withdrawError) || acts.busy.value" @click="confirmWithdraw">Withdraw</n-button>
                </n-space>
            </template>
        </n-modal>
    </div>
</template>

<script setup lang="ts">
// The release page's Regulatory submissions section (task TEA-30, design 3.5.4), Pro only, and the package
// page of the draft flow (task FDAW-32 3.6, 3.7): per kind the head, Start draft and Cancel, the draft card
// with its five acts, and the version history with each version's parts, record lines and manifest. The
// kinds are the host's (Release.regulatoryPackageKinds: switched on for the component, plus any the
// release holds a submission of), in that order; without them, the whole packageKinds catalog, which
// is read either way for its parts: a kind with a REQUIRED NARRATIVE part asks for the release's
// assessment narrative (the organization default or one for this release) before the Start form, and
// writes it first. While a draft is shown the panel polls it (3.7). Reasons,
// file names and the manifest are text bindings; downloads go through the one URL builder with the
// record's uuid and integer version (design 3.5.2).
import { computed, h, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import {
    NAlert, NButton, NDataTable, NDatePicker, NDropdown, NForm, NFormItem, NInput, NModal, NRadio, NRadioGroup, NSelect, NSpace, NTag, useNotification,
} from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import profilesQueries from '@/utils/profilesQueries'
import submissionQueries from '@/utils/submissionQueries'
import { graphqlErrorEntries, graphqlRefusalText } from '@/utils/graphqlErrorText'
import { PACKAGE_PART_HELP, packageKindLabel } from '@/utils/packageSettings'
import { labelOrHumanized, REQUIREMENT_LABELS } from '@/utils/fdaLabels'
import {
    CREATE_LIFECYCLE_REASON, DRAFT_REASON_LABEL, DRAFT_REASON_TEXT_LABEL, FDA_DECISION_LABELS, FDA_SUBMISSION_TYPE_HELP,
    FDA_SUBMISSION_TYPE_LABELS, FIRST_VERSION_REASON, RECORD_SENT_TYPE_HELP, SUBMISSION_FDA_NUMBER_MAX,
    SUBMISSION_REASON_MAX, TIMELINE_ENTRY_KIND_LABELS, canCreateSubmission, localDayOf, manifestDownloadRef, recordSentProblem,
    RECORD_SENT_WHAT_HAPPENS_HEADING, recordSentConsequences, recordSentShownProblem, submissionCancelHint, submissionCancelLabel,
    recordSentVariables, recordSentNumberOf, recordSentNumberHelp, fdaNumberActLabel, submissionActorText, submissionLastActWord, submissionSentActs, submissionSentLine,
    submissionStateNote, submissionDateText, submissionStateTagType, submissionStateText, packageTimelineLines, submissionVersionRows,
    TIMELINE_NOTE, TIMELINE_ACTIVITY_NOTE, submissionsAvailable,
    submissionVersionOptions, submissionNewerVersionText, submissionPartGroups, submissionPartsSummary,
    submissionVersionStateText, timelineEntryProblem, timelineEntryVariables, withdrawSentProblem, withdrawSentVariables,
    componentTypeWord, type RecordSentForm, type TimelineEntryForm, type WithdrawSentForm,
} from '@/utils/submissions'
import {
    DRAFT_NOT_FOUND, DRAFT_POLL_FAST_MAX, DRAFT_POLL_SLOW_MS, REPLACES_UNREAD, confirmationRecordLine, draftJobInFlight,
    draftPollDelay, draftReasonOptions, draftReplacesOptions, draftStartProblem, draftStillRunning, secondConfirmerOf,
} from '@/utils/submissionDrafts'
import { ArtifactDownloadRef, artifactDownloadUrl, downloadArtifactBytes, saveBlob } from '@/utils/artifactDownload'
import {
    DOWNLOAD_NOT_ASKED, fetchPackageFile, fetchPartBytes, packageFallbackName, packageZipUrl, recordOfReviewUrl, saveFile, type PackageDownloadKind,
} from '@/utils/packageDownloads'
import { NOT_PRINTABLE, PRINTABLE_PARTS, PRINT_BUTTON, PRINT_FAILED, printHtml, printableHtml, removePrintFrame } from '@/utils/documentPrint'
import { useSubmissionActs } from '@/utils/submissionActs'
import { FDA_PROSE_MAX_LENGTH } from '@/utils/fdaProseInput'
import { TEA_SHARE_BUTTON, teaShareButtonState, type TeaShare } from '@/utils/teaPublication'
import {
    NO_ORG_NARRATIVE, UPDATE_RELEASE_NARRATIVE_GQL, kindNeedsNarrative, narrativeChoiceError, narrativeChoiceVariables,
    narrativeInitialText,
} from '@/utils/submissionNarrative'
import { RERUN_CHECK_BUTTON, RERUN_CHECK_TITLE, canRerunCheck } from '@/utils/submissionCheckRerun'
// FDAW-173: Change reason and the cover summary edited from the draft card
import { NARRATIVE_EDIT_REBUILD, draftReasonEditProblem, type DraftReasonEditForm } from '@/utils/submissionDrafts'
// FDAW-230: the FDA documentation level edited from the draft card
import { DOCUMENTATION_LEVEL_HELP, documentationLevelText } from '@/utils/submissionDrafts'
import { DOCUMENTATION_LEVEL_LABELS, DOCUMENTATION_LEVEL_NOT_STATED } from '@/utils/submissions'
// FDAW-403: the cover summary's organization default as text, and a reason that cannot change shown as text
import { NARRATIVE_RELEASE_SCOPE, ORG_NARRATIVE_HEADING, ORG_NARRATIVE_WHERE_ADMIN, ORG_NARRATIVE_WHERE_LEAD,
    ORG_NARRATIVE_WHERE_LINK, orgNarrativeSettingsHref } from '@/utils/submissionNarrative'
import { NEW_VERSION_REASON_LABELS, REASON_FIXED_EDIT_NOTE, REASON_FIXED_START_NOTE, labelOf } from '@/utils/submissions'
import SubmissionDraftCard from './SubmissionDraftCard.vue'
import SubmissionCheckRerunDialog from './SubmissionCheckRerunDialog.vue'

const props = withDefaults(defineProps<{
    orgUuid?: string | null
    releaseUuid?: string | null
    releaseVersion?: string | null
    lifecycle?: string | null
    componentUuid?: string | null
    componentName?: string | null
    kinds?: string[] | null
    isWritable?: boolean
    canWriteOrg?: boolean
    canWriteFindingAnalysis?: boolean
    installationType?: string
    componentType?: string | null
    names?: Record<string, string>
    narrativeOverride?: string | null
    orgNarrative?: string | null
    teaView?: any
    teaActing?: boolean
    currentUser?: string | null
    /** FDAW-24 3.4: whether the host is the routed release page, whose URL names the shown kind and version. */
    routed?: boolean
    selectedKind?: string | null
    selectedVersion?: number | null
}>(), {
    orgUuid: null,
    releaseUuid: null,
    releaseVersion: null,
    lifecycle: null,
    componentUuid: null,
    componentName: null,
    kinds: null,
    isWritable: false,
    canWriteOrg: false,
    canWriteFindingAnalysis: false,
    installationType: 'OSS',
    componentType: null,
    names: () => ({}),
    narrativeOverride: null,
    orgNarrative: null,
    teaView: null,
    teaActing: false,
    currentUser: null,
    routed: false,
    selectedKind: null,
    selectedVersion: null,
})

const emit = defineEmits<{
    (e: 'narrative-saved', narrative: string): void, (e: 'share', share: TeaShare): void, (e: 'fix', verb: string, keys?: string[], truncated?: boolean, rule?: string, releaseSbom?: string | null): void,
    (e: 'select-version', kind: string, version: number): void
}>()

const NOT_DOWNLOADABLE = 'not downloadable: no artifact version recorded'

const notification = useNotification()
const catalogKinds = ref<any[]>([])
const heads = ref<any[]>([])
const loaded = ref(false)
const loadError = ref<string | null>(null)
// FDAW-24 3.4: the version the user picked per kind, until the URL's selection changes.
const pickedVersion = reactive<Record<string, number>>({})
const shownManifests = reactive<Record<string, boolean>>({})
// The package downloads of one version (FDAW-122), by `kind:version`: the request in flight and the last message.
const packageBusy = reactive<Record<string, string>>({})
const packageMessage = reactive<Record<string, string>>({})

const acts = useSubmissionActs({ client: graphqlClient, reload: () => read() })

// The drafts of this release and the organization's second-confirmer setting as the page read it: true or
// false when the answer holds this organization, null when the read failed or it is not in the answer (3.6).
const drafts = ref<any[]>([])
const secondConfirmer = ref<boolean | null>(null)
// FDAW-24 3.6: the release's discarded drafts with their acts (F-4), from the drafts read.
const discardedDrafts = ref<any[]>([])
/** FDAW-399 3.7: the draft activity of the release, read on its own; [] when the read fails or is not offered. */
const activities = ref<any[]>([])

const kindList = computed((): string[] => {
    const list = props.kinds ? [...props.kinds] : catalogKinds.value.map((k: any) => k.kind)
    for (const hd of heads.value) if (hd?.kind && !list.includes(hd.kind)) list.push(hd.kind)
    for (const d of drafts.value) if (d?.kind && !list.includes(d.kind)) list.push(d.kind)
    // FDAW-24 3.6: a kind whose only draft was discarded keeps its section, with its Timeline
    for (const d of discardedDrafts.value) if (d?.kind && !list.includes(d.kind)) list.push(d.kind)
    return list
})
const canCreate = computed(() => canCreateSubmission(props.lifecycle))
const actNames = computed(() => ({ componentName: props.componentName, releaseVersion: props.releaseVersion,
    componentType: props.componentType }))
const versionKey = (r: any) => r.version

// The assessment-narrative prompt (any release): open for a kind whose catalog entry has a REQUIRED
// NARRATIVE part (act `start`), or from the draft card's Edit cover summary (act `edit`, FDAW-16 3.8 item 3);
// the release's stored override is held here too, so a second act right after a write starts from it
// before the host's refresh lands.
const pending = ref<{ act: 'start' | 'edit', kind: string, head: any } | null>(null)
const narrativeText = ref('')
const narrativeSaving = ref(false)
const narrativeSaveError = ref<string | null>(null)
const storedOverride = ref<string | null>(props.narrativeOverride)
watch(() => props.narrativeOverride, (v) => { storedOverride.value = v })
const hasOrgNarrative = computed(() => Boolean((props.orgNarrative || '').trim()))
const narrativeProblem = computed(() => pending.value
    ? narrativeChoiceError(narrativeText.value, props.orgNarrative) : null)

function needsNarrative (kind: string): boolean {
    return kindNeedsNarrative(catalogKinds.value.find((k: any) => k?.kind === kind))
}

function openPrompt (act: 'start' | 'edit', kind: string, head: any) {
    narrativeText.value = narrativeInitialText(storedOverride.value, props.orgNarrative)
    narrativeSaveError.value = null
    pending.value = { act, kind, head }
}

function closePrompt () {
    if (narrativeSaving.value) return
    pending.value = null
}

/**
 * A readiness row's verb on the draft card (FDAW-16 3.8): Edit cover summary opens this panel's prompt for the
 * act `edit`; every other verb goes to the release page, which opens the dialog that fixes it.
 */
function fix (kind: string, verb: string, keys: string[] = [], truncated = false, rule?: string) {
    if (verb === 'EDIT_COVER_SUMMARY') openPrompt('edit', kind, headOf(kind))
    else emit('fix', verb, keys, truncated, rule, draftOf(kind)?.build?.releaseSbom?.serial ?? null)
}

// Change reason (FDAW-173 3.3): seeded with the draft's category and text, holding the revision read when it opened.
const reasonForm = ref<{ kind: string, draft: any, revision: number, hasHead: boolean,
    reasonOptions: { label: string, value: string }[], reasonCategory: string | null, reasonText: string } | null>(null)
// The fields bind through this: a slot may render once more after the form went null (FDAW-172's lesson).
const DETACHED_REASON = reactive({ kind: '', draft: null as any, revision: 0, hasHead: false,
    reasonOptions: [] as { label: string, value: string }[], reasonCategory: null as string | null, reasonText: '' })
const reasonFields = computed(() => reasonForm.value ?? DETACHED_REASON)
const reasonError = ref<string | null>(null)
const reasonProblem = computed(() => reasonForm.value
    ? draftReasonEditProblem(reasonForm.value as DraftReasonEditForm, reasonForm.value.draft) : null)

function openReasonForm (kind: string) {
    const draft = draftOf(kind)
    if (!draft) return
    const hasHead = Boolean(draft.submission ?? headOf(kind))
    reasonError.value = null
    reasonForm.value = reactive({ kind, draft, revision: draft.revision, hasHead, reasonOptions: draftReasonOptions(hasHead),
        reasonCategory: draft.reasonCategory ?? null, reasonText: draft.reasonText ?? '' })
}

function closeReasonForm () {
    if (acts.busy.value) return
    reasonForm.value = null
}

async function confirmReasonForm () {
    const f = reasonForm.value
    if (!f || reasonProblem.value || acts.busy.value) return
    const r = await acts.changeReason(f.draft, f.revision, f)
    if (r.ok) {
        if (reasonForm.value === f) reasonForm.value = null
    } else if (r.error !== null) reasonError.value = r.error
}

// Edit documentation level (FDAW-230 3.7): seeded with the draft's level, holding the revision read when it opened.
// The radio's value for Not stated is the empty string (a radio value cannot be null); Save sends it as null.
const DOCUMENTATION_LEVEL_CHOICES = [
    { key: 'none', value: '', label: DOCUMENTATION_LEVEL_NOT_STATED },
    ...Object.entries(DOCUMENTATION_LEVEL_LABELS).map(([value, label]) => ({ key: value, value, label })),
]
const levelForm = ref<{ kind: string, draft: any, revision: number, choice: string } | null>(null)
const DETACHED_LEVEL = reactive({ kind: '', draft: null as any, revision: 0, choice: '' })
const levelFields = computed(() => levelForm.value ?? DETACHED_LEVEL)
const levelError = ref<string | null>(null)

function openDocumentationLevelForm (kind: string) {
    const draft = draftOf(kind)
    if (!draft) return
    levelError.value = null
    levelForm.value = reactive({ kind, draft, revision: draft.revision,
        choice: typeof draft.documentationLevel === 'string' ? draft.documentationLevel : '' })
}

function closeDocumentationLevelForm () {
    if (acts.busy.value) return
    levelForm.value = null
}

async function confirmDocumentationLevelForm () {
    const f = levelForm.value
    if (!f || acts.busy.value) return
    const r = await acts.changeDocumentationLevel(f.draft, f.revision, f.choice || null)
    if (r.ok) {
        if (levelForm.value === f) levelForm.value = null
    } else if (r.error !== null) levelError.value = r.error
}

/** Start draft: the narrative prompt first for a kind that needs it, then the Start form. */
function startDraft (kind: string) {
    if (needsNarrative(kind)) openPrompt('start', kind, headOf(kind))
    else openStartForm(kind)
}

// The Start form: the reason category (FIRST_VERSION alone without a head), the reason text, and the
// replaceable versions of the component's other releases, read when the form opens (3.6).
const startForm = ref<{
    kind: string, hasHead: boolean, reasonOptions: { label: string, value: string }[], reasonCategory: string | null,
    reasonText: string, replaces: string | null, replacesOptions: { label: string, value: string }[] | null, replacesError: boolean,
} | null>(null)
// FDAW-172 3.3: the Start fields' stand-in once the form closed (see sentFields)
const DETACHED_START = reactive({ kind: '', hasHead: false, reasonOptions: [] as { label: string, value: string }[],
    reasonCategory: null as string | null, reasonText: '', replaces: null as string | null,
    replacesOptions: null as { label: string, value: string }[] | null, replacesError: false })
const startFields = computed(() => startForm.value ?? DETACHED_START)
const startProblem = computed(() => startForm.value
    ? draftStartProblem(startForm.value.reasonCategory, startForm.value.reasonText) : null)

function openStartForm (kind: string) {
    const hasHead = Boolean(headOf(kind))
    const form = reactive({ kind, hasHead, reasonOptions: draftReasonOptions(hasHead),
        reasonCategory: hasHead ? null : FIRST_VERSION_REASON as string | null, reasonText: '', replaces: null as string | null,
        replacesOptions: null as { label: string, value: string }[] | null, replacesError: false })
    startForm.value = form
    readReplaceable(form)
}

async function readReplaceable (form: any) {
    try {
        const resp: any = await graphqlClient.query({ query: submissionQueries.SubmissionsOfComponentGql,
            variables: { component: props.componentUuid, kind: form.kind, state: null }, fetchPolicy: 'no-cache' })
        form.replacesOptions = draftReplacesOptions(resp?.data?.submissionsOfComponent ?? [], props.releaseUuid as string)
    } catch (err: any) {
        console.error(err)
        form.replacesError = true
    }
}

function closeStartForm () {
    if (acts.busy.value) return
    startForm.value = null
}

async function confirmStartForm () {
    const form = startForm.value
    if (!form || startProblem.value || acts.busy.value) return
    const started = await acts.start(props.releaseUuid as string, form.kind, { reasonCategory: form.reasonCategory as string,
        reasonText: form.reasonText, replaces: form.replaces })
    if (started && startForm.value === form) startForm.value = null
}

// The forms of the acts on a Final or Sent head (FDAW-10 3.7): each holds the head as read when it opened, and
// sends through useSubmissionActs; a refused act keeps the form open with the server's sentence in its dialog.
const optionsOf = (table: Record<string, string>) => Object.entries(table).map(([value, label]) => ({ label, value }))
const FDA_TYPE_OPTIONS = optionsOf(FDA_SUBMISSION_TYPE_LABELS)
const TIMELINE_KIND_OPTIONS = optionsOf(TIMELINE_ENTRY_KIND_LABELS)
const DECISION_OPTIONS = optionsOf(FDA_DECISION_LABELS)
const MORE_OPTIONS = [{ label: 'Withdraw', key: 'withdraw' }]
const recordSentForm = ref<{ head: any, form: RecordSentForm } | null>(null)
const timelineForm = ref<{ head: any, form: TimelineEntryForm } | null>(null)
const withdrawForm = ref<{ head: any, form: WithdrawSentForm } | null>(null)
const recordSentError = computed(() => recordSentForm.value ? recordSentProblem(recordSentForm.value.form) : null)
// FDAW-402: the problem line shows after a field change, a blur of the type or a press of Record as sent, not on open
const recordSentShown = ref(false)
const recordSentShownError = computed(() => recordSentForm.value ? recordSentShownProblem(recordSentForm.value.form, recordSentShown.value) : null)
// FDAW-172 3.3: the fields sit in n-form-item slots, which may render once more after the form closed; they bind
// to a detached stand-in then, never to a null form
const DETACHED_SENT = reactive<RecordSentForm>({ sentDate: null, submissionType: null, fdaNumber: '' })
const sentFields = computed(() => recordSentForm.value?.form ?? DETACHED_SENT)
// FDAW-172 3.3: FDA's page for the chosen submission type; none before a type is chosen
const recordSentTypeHelp = computed(() => {
    const t = recordSentForm.value?.form.submissionType
    return t ? (FDA_SUBMISSION_TYPE_HELP[t] ?? null) : null
})
const timelineError = computed(() => timelineForm.value ? timelineEntryProblem(timelineForm.value.form) : null)
const withdrawError = computed(() => withdrawForm.value ? withdrawSentProblem(withdrawForm.value.form) : null)

function openRecordSentForm (kind: string) {
    recordSentShown.value = false
    recordSentForm.value = reactive({ head: headOf(kind), form: { sentDate: localDayOf(Date.now()), submissionType: null, fdaNumber: recordSentNumberOf(headOf(kind)) } })
}

function openTimelineForm (kind: string) {
    timelineForm.value = reactive({ head: headOf(kind), form: { entryKind: null, entryDate: localDayOf(Date.now()), decision: null, note: '' } })
}

function openWithdrawForm (kind: string) {
    withdrawForm.value = reactive({ head: headOf(kind), form: { withdrawnDate: localDayOf(Date.now()), reason: '' } })
}

function moreSelected (kind: string, key: string) {
    if (key === 'withdraw') openWithdrawForm(kind)
}

function closeSentForms () {
    if (acts.busy.value) return
    recordSentShown.value = false
    recordSentForm.value = null
    timelineForm.value = null
    withdrawForm.value = null
}

async function confirmRecordSent () {
    const f = recordSentForm.value
    recordSentShown.value = true
    if (!f || recordSentError.value || acts.busy.value) return
    if (await acts.recordSent(recordSentVariables(f.head, f.form)) && recordSentForm.value === f) recordSentForm.value = null
}

async function confirmTimeline () {
    const f = timelineForm.value
    if (!f || timelineError.value || acts.busy.value) return
    if (await acts.addTimelineEntry(timelineEntryVariables(f.head, f.form)) && timelineForm.value === f) timelineForm.value = null
}

async function confirmWithdraw () {
    const f = withdrawForm.value
    if (!f || withdrawError.value || acts.busy.value) return
    if (await acts.withdrawSent(withdrawSentVariables(f.head, f.form)) && withdrawForm.value === f) withdrawForm.value = null
}

/** FDAW-24 3.6: the package's whole Timeline: the head's acts, the kind's discarded drafts' acts, the last TEA share. */
function timelineOf (kind: string) {
    return packageTimelineLines(headOf(kind), discardedDrafts.value.filter((d: any) => d?.kind === kind), props.teaView,
        activities.value.filter((a: any) => a?.kind === kind))
}

/** FDAW-399 3.6: the note under the Timeline heading; the activity sentences only with a "While drafting" line. */
function timelineNoteOf (kind: string): string {
    return TIMELINE_NOTE + (timelineOf(kind).some(line => line.activity) ? TIMELINE_ACTIVITY_NOTE : '')
}

/** Writes the release's narrative when the text changes it; false (the error shown) when the write fails. */
async function saveNarrativeChoice (): Promise<boolean> {
    const vars = narrativeChoiceVariables(props.releaseUuid as string, props.orgUuid as string,
        narrativeText.value, storedOverride.value)
    if (!vars) return true
    narrativeSaving.value = true
    try {
        const resp: any = await graphqlClient.mutate({ mutation: UPDATE_RELEASE_NARRATIVE_GQL, variables: { release: vars } })
        const saved = resp?.data?.updateRelease?.fdaAssessmentNarrative ?? (vars.fdaAssessmentNarrative as string)
        storedOverride.value = saved || null
        emit('narrative-saved', saved || '')
        return true
    } catch (err: any) {
        console.error(err)
        narrativeSaveError.value = graphqlRefusalText(err)
        return false
    } finally {
        narrativeSaving.value = false
    }
}

async function confirmPrompt () {
    const p = pending.value
    if (!p || narrativeProblem.value || narrativeSaving.value) return
    if (!await saveNarrativeChoice()) return
    pending.value = null
    // `edit` saves and closes; the draft read again shows the moved narrative line and the row
    if (p.act === 'start') openStartForm(p.kind)
    else read()
}

function headOf (kind: string): any {
    return heads.value.find((hd: any) => hd?.kind === kind) ?? null
}

function draftOf (kind: string): any {
    return drafts.value.find((d: any) => d?.kind === kind) ?? null
}

/** The head's newest version: the one at latestVersion, else the highest the head lists. */
function latestOf (kind: string): any {
    const versions: any[] = headOf(kind)?.versions ?? []
    if (!versions.length) return null
    const latest = headOf(kind)?.latestVersion
    return versions.find((v: any) => v?.version === latest)
        ?? versions.reduce((a: any, b: any) => ((b?.version ?? 0) > (a?.version ?? 0) ? b : a))
}

/**
 * The version the package page shows of a kind (FDAW-24 3.4): the user's pick; else the URL's version when the URL
 * names this kind (or no kind) and the head has that version; else the newest. A version the head lacks falls back.
 */
function shownVersionOf (kind: string): any {
    const versions: any[] = headOf(kind)?.versions ?? []
    const byNumber = (n: number | null | undefined) => (n == null ? null : versions.find((v: any) => v?.version === n) ?? null)
    const picked = byNumber(pickedVersion[kind])
    if (picked) return picked
    if (props.selectedVersion != null && (props.selectedKind == null || props.selectedKind === kind)) {
        const named = byNumber(props.selectedVersion)
        if (named) return named
    }
    return latestOf(kind)
}

/** A version picked in the switcher or the versions table: shown here, and the routed page's URL names it. */
function pickVersion (kind: string, version: number) {
    pickedVersion[kind] = version
    emit('select-version', kind, version)
}

/** Finalize of a kind's draft; on a written version the page shows it (FDAW-316 3.1), the URL included. */
async function finalizeOf (kind: string) {
    const n = await acts.finalize(draftOf(kind), actNames.value, secondConfirmer.value)
    if (n != null && (headOf(kind)?.versions ?? []).some((v: any) => v?.version === n)) pickVersion(kind, n)
}

// F-4: a changed URL wins over an earlier pick (a link to another version of the same release shows that version).
watch(() => [props.selectedKind, props.selectedVersion], () => {
    for (const k of Object.keys(pickedVersion)) delete pickedVersion[k]
})

/** Share with customers on the head of a kind (FDAW-39 3.8): shown from Final onward while the release's TEA settings publish. */
function shareState (kind: string): { shown: boolean, disabled: boolean, title: string } {
    return teaShareButtonState(props.teaView, headOf(kind), { writable: props.isWritable,
        busy: props.teaActing || acts.busy.value })
}

/** The share click: the release page runs the TEA publish or re-publish with this head's facts. */
function share (kind: string) {
    if (shareState(kind).disabled) return
    const head = headOf(kind)
    emit('share', { kind, latestVersion: head?.latestVersion, state: head?.state,
        profileName: latestOf(kind)?.sbomProfile?.name ?? null })
}

function versionRows (kind: string): any[] {
    return submissionVersionRows(headOf(kind), props.names, componentTypeWord(props.componentType))
}

async function copy (text: string) {
    try {
        await navigator.clipboard.writeText(text)
        notification.success({ content: 'Copied', duration: 2000 })
    } catch (err: any) {
        console.error(err)
        notification.error({ content: 'Failed to copy', duration: 3000 })
    }
}

async function download (ref: ArtifactDownloadRef, mediaType?: string | null) {
    try {
        const bytes = await downloadArtifactBytes(artifactDownloadUrl(ref.uuid, true, ref.version))
        saveBlob(bytes, ref.fileName, mediaType || undefined)
    } catch (err: any) {
        console.error(err)
        notification.error({ content: 'Download failed: ' + String(err?.message ?? err), duration: 5000 })
    }
}

/** The Final zip or the record of review of one version: one request, the file saved, or the message under the buttons. */
async function packageDownload (what: PackageDownloadKind, kind: string, v: any) {
    const key = kind + ':' + v?.version
    if (packageBusy[key]) return
    packageBusy[key] = what
    delete packageMessage[key]
    try {
        const head = headOf(kind)
        const url = what === 'zip' ? packageZipUrl(head?.uuid, v?.version)
            : recordOfReviewUrl(head?.uuid, v?.version, what === 'record-json' ? 'json' : 'html')
        const result = await fetchPackageFile(what, url, packageFallbackName(what, v?.version))
        if (result.ok) saveFile(result.blob, result.fileName)
        else packageMessage[key] = result.message
    } catch (err: any) {
        // no request was made, or the browser refused the save: a constant sentence, never the thrown text
        console.error(err)
        packageMessage[key] = DOWNLOAD_NOT_ASKED
    } finally {
        delete packageBusy[key]
    }
}

/**
 * Print or save as PDF of a generated HTML part (FDAW-122): its stored bytes, in the sandboxed print frame only.
 * A refused or failed fetch is the page's sentence for that answer, under the buttons, as for a package download.
 */
async function printPart (key: string, ref: ArtifactDownloadRef) {
    if (packageBusy[key]) return
    packageBusy[key] = 'print'
    delete packageMessage[key]
    try {
        const fetched = await fetchPartBytes(artifactDownloadUrl(ref.uuid, true, ref.version))
        if (!fetched.ok) {
            packageMessage[key] = fetched.message
            return
        }
        const html = printableHtml(fetched.bytes)
        if (html === null) packageMessage[key] = NOT_PRINTABLE
        else printHtml(html, () => { packageMessage[key] = PRINT_FAILED })
    } catch (err: any) {
        console.error(err)
        packageMessage[key] = DOWNLOAD_NOT_ASKED
    } finally {
        delete packageBusy[key]
    }
}

function shaCell (full: string, short: string) {
    return full
        ? h('span', { title: full, 'data-testid': 'submission-sha256' }, [short, ' ', h(NButton, { size: 'tiny', quaternary: true, 'aria-label': 'Copy sha256',
            onClick: () => copy(full) }, () => 'copy')])
        : ''
}

const partColumnsOf = (key: string) => [
    { key: 'label', title: 'Part', render: (r: any) => h('span', { title: PACKAGE_PART_HELP[r.part] }, r.label) },
    { key: 'requirement', title: 'Requirement', minWidth: 120, render: (r: any) => labelOrHumanized(REQUIREMENT_LABELS, r.requirement) },
    { key: 'outcome', title: 'Outcome', render: (r: any) => r.outcome === 'SKIPPED'
        ? r.outcomeLabel + (r.skipText ? ': ' + r.skipText : '') : r.outcomeLabel },
    { key: 'fileName', title: 'File name' },
    { key: 'mediaType', title: 'Media type' },
    { key: 'size', title: 'Size (bytes)', render: (r: any) => r.size != null ? String(r.size) : '' },
    { key: 'sha256', title: 'SHA-256', render: (r: any) => shaCell(r.sha256, r.sha256Short) },
    {
        key: 'download',
        title: 'Download',
        render: (r: any) => r.download
            ? [h(NButton, { size: 'tiny', 'data-testid': 'submission-download', title: 'Download ' + r.download.fileName,
                'aria-label': 'Download ' + r.download.fileName, onClick: () => download(r.download, r.mediaType) }, () => 'Download'),
            PRINTABLE_PARTS.includes(r.part)
                ? h(NButton, { size: 'tiny', style: 'margin-left: 6px;', 'data-testid': 'submission-print',
                    'aria-label': PRINT_BUTTON + ': ' + r.download.fileName, loading: packageBusy[key] === 'print',
                    disabled: Boolean(packageBusy[key]), onClick: () => printPart(key, r.download) }, () => PRINT_BUTTON)
                : null]
            : (r.outcome === 'SKIPPED' ? '' : h('span', { class: 'text-muted', title: NOT_DOWNLOADABLE,
                'data-testid': 'submission-not-downloadable' }, NOT_DOWNLOADABLE)),
    },
]

/** FDAW-24 3.7: the Attached documents table: not printable parts, so a download without print. */
const attachedColumns = [
    { key: 'fileName', title: 'File name' },
    { key: 'mediaType', title: 'Media type' },
    { key: 'size', title: 'Size (bytes)', render: (r: any) => r.size != null ? String(r.size) : '' },
    { key: 'sha256', title: 'SHA-256', render: (r: any) => shaCell(r.sha256, r.sha256Short) },
    {
        key: 'download',
        title: 'Download',
        render: (r: any) => r.download
            ? h(NButton, { size: 'tiny', 'data-testid': 'submission-download', title: 'Download ' + r.download.fileName,
                'aria-label': 'Download ' + r.download.fileName, onClick: () => download(r.download, r.mediaType) }, () => 'Download')
            : h('span', { class: 'text-muted', title: NOT_DOWNLOADABLE, 'data-testid': 'submission-not-downloadable' }, NOT_DOWNLOADABLE),
    },
]

/** One version's parts, attached documents, downloads and manifest: the version block of the package page. */
function versionDetail (kind: string, v: any) {
    const key = kind + ':' + v?.version
    const manifest = manifestDownloadRef(v)
    const groups = submissionPartGroups(v)
    const busy = packageBusy[key]
    const packageButton = (what: PackageDownloadKind, testid: string, label: string, first = false) => h(NButton, { size: 'tiny',
        style: first ? '' : 'margin-left: 6px;', 'data-testid': testid, loading: busy === what, disabled: Boolean(busy),
        onClick: () => packageDownload(what, kind, v) }, () => label)
    return h('div', { class: 'submission-version-detail' }, [
        h('div', { class: 'submission-package-block', 'data-testid': 'submission-package-' + kind + '-' + v?.version }, [
            packageButton('zip', 'submission-zip-download', 'Download zip', true),
            packageButton('record-html', 'submission-record-html', 'Record of review (HTML)'),
            packageButton('record-json', 'submission-record-json', 'Record of review (JSON)'),
            packageMessage[key] ? h(NAlert, { type: 'warning', showIcon: false, class: 'submission-package-message',
                'data-testid': 'submission-package-message' }, () => packageMessage[key]) : null,
        ]),
        h(NDataTable, { 'data-testid': 'submission-parts-' + kind + '-' + v?.version, columns: partColumnsOf(key),
            data: groups.files, rowKey: (r: any) => r.key, size: 'small', pagination: false, bordered: false }),
        // FDAW-24 3.7: the version's attached documents (its RAW_ARTIFACTS rows), on their own
        h('div', { class: 'submission-latest-heading submission-attached-heading' }, 'Attached documents'),
        groups.attached.length
            ? h(NDataTable, { 'data-testid': 'submission-attached-' + kind + '-' + v?.version, columns: attachedColumns,
                data: groups.attached, rowKey: (r: any) => r.key, size: 'small', pagination: false, bordered: false })
            : h('div', { class: 'text-muted', 'data-testid': 'submission-attached-none' }, groups.attachedSkipText),
        ...(v?.confirmations ?? []).map((c: any) => h('div', { 'data-testid': 'submission-confirmation', class: 'submission-confirmation' },
            confirmationRecordLine(c))),
        h('div', { class: 'submission-manifest-block' }, [
            manifest
                ? h(NButton, { size: 'tiny', 'data-testid': 'submission-manifest-download', title: 'Download ' + manifest.fileName,
                    'aria-label': 'Download ' + manifest.fileName, onClick: () => download(manifest, 'application/json') },
                () => 'Download manifest')
                : h('span', { class: 'text-muted', title: NOT_DOWNLOADABLE }, NOT_DOWNLOADABLE),
            h(NButton, { size: 'tiny', style: 'margin-left: 6px;', 'data-testid': 'submission-manifest-show',
                onClick: () => { shownManifests[key] = !shownManifests[key] } }, () => shownManifests[key] ? 'Hide manifest' : 'Show manifest'),
            h('span', { style: 'margin-left: 8px; word-break: break-all;' }, ['manifest sha256 ', v?.manifestSha256 ?? '', ' ',
                h(NButton, { size: 'tiny', quaternary: true, 'aria-label': 'Copy manifest sha256',
                    onClick: () => copy(v?.manifestSha256 ?? '') }, () => 'copy')]),
            shownManifests[key] ? h('pre', { 'data-testid': 'submission-manifest',
                style: 'white-space: pre-wrap; word-break: break-all; max-height: 400px; overflow: auto;' }, v?.manifest ?? '') : null,
        ]),
    ])
}

// The version whose check is re-run (FDAW-16 3.9a), or null: the dialog asks the server when it opens.
const rerunOf = ref<{ submission: string, version: number } | null>(null)

/**
 * Re-run check on a version row that keeps a check: offered where the version's Check report part can be
 * downloaded, as the part's own Download is; the server refuses a caller without the download right.
 */
function rerunCell (kind: string, r: any) {
    if (!canRerunCheck(r.versionObject)) return ''
    return h(NButton, { size: 'tiny', 'data-testid': 'submission-check-rerun', title: RERUN_CHECK_TITLE,
        onClick: () => { rerunOf.value = { submission: headOf(kind)?.uuid, version: r.version } } }, () => RERUN_CHECK_BUTTON)
}

// The template's handle on versionDetail; defined once, so the inline block is not remounted per render.
const VersionDetail = (p: { kind: string, version: any }) => versionDetail(p.kind, p.version)

function versionColumns (kind: string) {
    return [
        // FDAW-24 3.4: the switcher replaced the expand column; the Version cell picks that version
        { key: 'version', title: 'Version', render: (r: any) => h(NButton, { text: true, type: 'primary', 'data-testid': 'submission-version-pick',
            onClick: () => pickVersion(kind, r.version) }, () => 'v' + r.version) },
        { key: 'state', title: 'State', render: (r: any) => h('span', { 'data-testid': 'submission-version-state' },
            submissionVersionStateText(headOf(kind), r.versionObject)) },
        { key: 'createdDate', title: 'Created', render: (r: any) => submissionDateText(r.createdDate) },
        { key: 'createdBy', title: 'By', render: (r: any) => r.createdBy
            ? h('span', { 'data-testid': 'submission-actor', title: r.createdBy }, submissionActorText(r.createdByName, r.createdBy))
            : '' },
        { key: 'reason', title: 'Reason', render: (r: any) => h('span', { 'data-testid': 'submission-reason', style: 'white-space: pre-wrap;' }, r.reason) },
        { key: 'documentationLevel', title: 'Documentation level', render: (r: any) => h('span', { 'data-testid': 'submission-documentation-level' },
            documentationLevelText(r.versionObject?.documentationLevel)) },
        { key: 'settingsLabel', title: 'Settings' },
        { key: 'profileLabel', title: 'SBOM profile' },
        { key: 'parts', title: 'Parts', render: (r: any) => h('span', { 'data-testid': 'submission-parts-summary' }, submissionPartsSummary(r)) },
        { key: 'manifestSha256', title: 'Manifest sha256', render: (r: any) => shaCell(r.manifestSha256, r.manifestSha256Short) },
        { key: 'check', title: 'Check', render: (r: any) => rerunCell(kind, r) },
    ]
}

/** The setting held for this organization: true or false when the answer holds it, else null (3.6). */
function settingOf (resp: any): boolean | null {
    return secondConfirmerOf(resp, props.orgUuid)
}

function readSetting () {
    return graphqlClient.query({ query: submissionQueries.OrgSecondConfirmerGql, fetchPolicy: 'no-cache' })
}

async function read () {
    if (!props.releaseUuid) return
    clearPoll()
    loadError.value = null
    try {
        // The catalog always: its parts tell which kinds carry the assessment narrative. With the
        // host's kinds the rows are those, and a failed catalog read only loses the narrative prompt.
        // The drafts are required like the heads; a failed setting read is the setting not read.
        const kindsRead = graphqlClient.query({ query: profilesQueries.PackageKindsGql, fetchPolicy: 'no-cache' })
        const [k, s, d, o]: any[] = await Promise.all([
            props.kinds ? kindsRead.catch((err: any) => { console.error(err); return null }) : kindsRead,
            graphqlClient.query({ query: submissionQueries.SubmissionsOfReleaseGql, variables: { release: props.releaseUuid },
                fetchPolicy: 'no-cache' }),
            graphqlClient.query({ query: submissionQueries.ReleaseDraftsGql, variables: { releaseID: props.releaseUuid,
                orgID: props.orgUuid }, fetchPolicy: 'no-cache' }),
            readSetting().catch((err: any) => { console.error(err); return null }),
        ])
        if (unmounted) return
        if (k) catalogKinds.value = k.data.packageKinds ?? []
        heads.value = s.data.submissionsOfRelease ?? []
        drafts.value = d?.data?.release?.drafts ?? []
        discardedDrafts.value = d?.data?.release?.discardedDrafts ?? []
        secondConfirmer.value = settingOf(o)
        loaded.value = true
        const now = Date.now()
        for (const key of Object.keys(fastPolls)) delete fastPolls[key]
        for (const dr of drafts.value) {
            fastPolls[dr.uuid] = 0
            lastFullRead[dr.uuid] = now
            requestedAtOf[dr.uuid] = dr.job?.requestedAt ?? null
        }
        settingReadAt = now
        schedulePoll()
        void readActivities()
    } catch (err: any) {
        console.error(err)
        if (unmounted) return
        heads.value = []
        drafts.value = []
        discardedDrafts.value = []
        activities.value = []
        loadError.value = graphqlRefusalText(err)
    }
}

/**
 * FDAW-399 3.7: the draft activity of the release, its own request after the release read, on a page read only (never
 * from the poll). Any failure (a CE schema, a refusal) leaves no activity and never fails the panel.
 */
async function readActivities () {
    if (!props.releaseUuid || !submissionsAvailable(props.installationType)) {
        activities.value = []
        return
    }
    try {
        const r: any = await graphqlClient.query({ query: submissionQueries.DraftActivityOfReleaseGql,
            variables: { release: props.releaseUuid }, fetchPolicy: 'no-cache' })
        if (unmounted) return
        activities.value = r?.data?.draftActivityOfRelease ?? []
    } catch (err: any) {
        console.error(err)
        if (unmounted) return
        activities.value = []
    }
}

// Polling (3.7): one timer, a chain of setTimeout. A job in flight is read alone every 5 seconds for at
// most DRAFT_POLL_FAST_MAX polls; every other draft, and the setting, every 30 seconds. Nothing is read
// while the browser tab is hidden, an act runs or a form is open, nor after the panel is unmounted, and a
// panel without a draft has no timer. A poll never opens a dialog or shows the load error.
const fastPolls = reactive<Record<string, number>>({})
const lastFullRead: Record<string, number> = {}
const requestedAtOf: Record<string, string | null> = {}
let settingReadAt = 0
let pollTimer: ReturnType<typeof setTimeout> | null = null
let unmounted = false

function inFlight (draft: any): boolean {
    return draftJobInFlight(draft)
}

function stillRunning (draft: any): boolean {
    return draftStillRunning(draft, fastPolls[draft?.uuid] ?? 0)
}

function clearPoll () {
    if (pollTimer !== null) clearTimeout(pollTimer)
    pollTimer = null
}

function schedulePoll () {
    clearPoll()
    if (unmounted || !drafts.value.length) return
    const delay = Math.min(...drafts.value.map((d: any) => draftPollDelay(d, fastPolls[d.uuid] ?? 0)))
    pollTimer = setTimeout(tick, delay)
}

/** A poll that failed: true (a full read owed) for the server's `Draft not found`; anything else is logged. */
function pollFailed (err: any): boolean {
    if (graphqlErrorEntries(err)[0]?.message === DRAFT_NOT_FOUND) return true
    console.error(err)
    return false
}

/** Replaces the held draft of that uuid; its fast polls start again when its job was requested again. */
function replaceDraft (uuid: string, next: any) {
    const i = drafts.value.findIndex((d: any) => d?.uuid === uuid)
    if (i < 0) return
    const requestedAt = next?.job?.requestedAt ?? null
    if (requestedAt !== requestedAtOf[uuid]) {
        fastPolls[uuid] = 0
        requestedAtOf[uuid] = requestedAt
    }
    drafts.value.splice(i, 1, next)
}

function pollJob (uuid: string): Promise<boolean> {
    fastPolls[uuid] = (fastPolls[uuid] ?? 0) + 1
    return graphqlClient.query({ query: submissionQueries.DraftJobGql, variables: { uuid }, fetchPolicy: 'no-cache' })
        .then((resp: any) => {
            const answered = resp?.data?.draft
            if (!answered) return true
            const held = drafts.value.find((d: any) => d?.uuid === uuid)
            if (held) replaceDraft(uuid, { ...held, state: answered.state, revision: answered.revision, job: answered.job })
            return !inFlight(answered)
        }, pollFailed)
}

function pollDraft (uuid: string): Promise<boolean> {
    return graphqlClient.query({ query: submissionQueries.DraftGql, variables: { uuid }, fetchPolicy: 'no-cache' })
        .then((resp: any) => {
            lastFullRead[uuid] = Date.now()
            const answered = resp?.data?.draft
            if (!answered) return true
            replaceDraft(uuid, answered)
            return false
        }, (err: any) => {
            lastFullRead[uuid] = Date.now()
            return pollFailed(err)
        })
}

async function tick () {
    pollTimer = null
    if (unmounted) return
    if (document.hidden || acts.busy.value || startForm.value !== null || pending.value !== null || recordSentForm.value !== null
        || timelineForm.value !== null || withdrawForm.value !== null) {
        schedulePoll()
        return
    }
    const now = Date.now()
    const reads: Promise<boolean>[] = []
    for (const draft of [...drafts.value]) {
        if (inFlight(draft) && (fastPolls[draft.uuid] ?? 0) < DRAFT_POLL_FAST_MAX) reads.push(pollJob(draft.uuid))
        else if (now - (lastFullRead[draft.uuid] ?? 0) >= DRAFT_POLL_SLOW_MS) reads.push(pollDraft(draft.uuid))
    }
    const fullReadOwed = (await Promise.all(reads)).some(Boolean)
    if (unmounted) return
    if (!fullReadOwed && Date.now() - settingReadAt >= DRAFT_POLL_SLOW_MS) {
        try {
            secondConfirmer.value = settingOf(await readSetting())
        } catch (err: any) {
            console.error(err)
        }
        settingReadAt = Date.now()
        if (unmounted) return
    }
    if (fullReadOwed) await read()
    else schedulePoll()
}

onMounted(read)
watch(() => props.releaseUuid, () => { clearPoll(); read() })
onBeforeUnmount(() => {
    unmounted = true
    clearPoll()
    removePrintFrame()
})

defineExpose({ read })
</script>

<style scoped>
.submission-kind {
    margin-bottom: 1rem;
}
.submission-head {
    margin-bottom: 0.5rem;
}
/* FDAW-240: the gap of n-space medium (row 8px, column 12px), without its item wrappers */
.submission-actions {
    margin-top: 4px;
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px 12px;
}
.submission-latest {
    margin-bottom: 0.5rem;
}
.submission-latest-heading {
    font-weight: 600;
    margin-bottom: 4px;
}
/* FDAW-24 3.4: the version switcher's heading row */
.submission-version-switch {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 4px;
}
.submission-version-switch .submission-latest-heading {
    margin-bottom: 0;
}
.submission-version-select {
    min-width: 220px;
    max-width: 420px;
}
.submission-attached-heading {
    margin-top: 6px;
}
.submission-manifest-block {
    margin-top: 6px;
}
.submission-package-block {
    margin-bottom: 6px;
}
.submission-package-message {
    margin-top: 6px;
}
.submission-sent-line {
    margin-top: 2px;
}
.submission-timeline {
    margin-bottom: 0.5rem;
}
/* FDAW-399 3.7: a "While drafting" line is counts, not an act: muted */
.submission-timeline-activity {
    color: var(--n-text-color-3, #8a8a8a);
}
.narrative-heading {
    font-weight: 600;
    margin-bottom: 4px;
}
.narrative-org-default {
    white-space: pre-wrap;
    max-height: 8em;
    overflow-y: auto;
    padding: 6px 10px;
    background: rgba(128, 128, 128, 0.08);
    border-radius: 3px;
}
.draft-reason-fixed {
    padding: 4px 0;
}
.narrative-line {
    margin-top: 8px;
}
.record-sent-what-happens { margin-top: 12px; }
/* FDAW-172 T-1: the Record as sent and Change reason fields, spaced as n-space vertical (medium, 8px) without its item keys */
.record-sent-fields, .draft-reason-edit-fields {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
}
/* FDAW-240: the Start draft, timeline and withdraw fields, as n-space vertical (full-width items, 8px apart) */
.draft-start-fields, .timeline-fields, .withdraw-fields {
    display: flex;
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
}
.record-sent-fields > .n-form-item, .draft-reason-edit-fields > .n-form-item, .draft-reason-edit-fields > .n-alert {
    align-self: stretch;
}
/* FDAW-230: the documentation level choice, one option per line, and the modal's buttons at the end */
.documentation-level-options {
    display: flex;
    flex-direction: column;
    gap: 4px;
}
.documentation-level-footer {
    display: flex;
    justify-content: flex-end;
    gap: 12px;
}
</style>
