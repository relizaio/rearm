<template>
    <n-modal preset="card" :show="show" title="Confirm organization-wide assessments for this release"
             style="width: 70%; max-width: 1100px;" @update:show="onClose">
        <div data-testid="confirm-org-assessments">
            <n-spin :show="loading">
                <n-alert v-if="refusal" type="error" :show-icon="false" data-testid="confirm-org-assessments-refusal"
                         style="margin-bottom: 12px;">{{ refusal }}</n-alert>
                <p v-if="!loading && entries.length === 0" data-testid="confirm-org-assessments-empty">{{ NONE_TEXT }}</p>
                <template v-if="entries.length > 0">
                    <n-button text type="primary" :disabled="sending || completeCount === 0"
                              data-testid="confirm-org-assessments-select-all" @click="selectAllComplete">Select all complete</n-button>
                    <div v-for="e in entries" :key="keyOf(e)" class="entry" data-testid="confirm-org-assessments-entry">
                        <div class="head">
                            <n-checkbox v-if="e.complete" :checked="selected.includes(keyOf(e))" :disabled="sending"
                                        data-testid="confirm-org-assessments-check"
                                        @update:checked="(v: boolean) => toggle(e, v)" />
                            <strong>{{ e.vulnId }} on {{ e.purl }}</strong>
                        </div>
                        <div class="facts">
                            <span>{{ analysisStateLabel(e.state) }}</span>
                            <span v-if="e.justification">, {{ analysisJustificationLabel(e.justification) }}</span>
                            <span>; assessed by {{ e.analyst }}, {{ e.assessedAt }}</span>
                        </div>
                        <div class="explanation" style="white-space: pre-wrap; overflow-wrap: anywhere;" data-testid="confirm-org-assessments-details">{{ e.details }}</div>
                        <div v-if="!e.complete" class="incomplete" data-testid="confirm-org-assessments-incomplete">{{ INCOMPLETE_TEXT }}</div>
                    </div>
                    <p class="statement" data-testid="confirm-org-assessments-statement">{{ statement }}</p>
                    <n-space>
                        <n-button type="primary" :disabled="selected.length === 0 || sending" :loading="sending"
                                  data-testid="confirm-org-assessments-confirm" @click="confirm">{{ buttonText }}</n-button>
                        <n-button :disabled="sending" @click="onClose(false)">Cancel</n-button>
                    </n-space>
                </template>
            </n-spin>
        </div>
    </n-modal>
</template>

<script setup lang="ts">
/**
 * FDAW-165 3.9: the organization-wide assessments that answer findings of one release, each confirmable for that
 * release. The server copies each selected one into an assessment of this release under the confirming person's name,
 * keyed by the record and the entry as loaded; a refusal shows the server's text and the list is read again.
 *
 * Every value is shown as interpolated text, never as HTML: the explanation is free text any analyst of the
 * organization wrote, and its line breaks are kept with CSS.
 */
import { computed, ref, watch } from 'vue'
import { NModal, NCheckbox, NButton, NSpace, NSpin, NAlert, useNotification } from 'naive-ui'
import gql from 'graphql-tag'
import graphqlClient from '@/utils/graphql'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { analysisStateLabel, analysisJustificationLabel } from '@/utils/findingAnalysisLabels'
import { ORG_ASSESSMENTS_TO_CONFIRM_QUERY, CONFIRM_ORG_ASSESSMENTS_MUTATION } from '@/utils/vulnAnalysisQueries'

export interface OrgAssessmentToConfirm {
    orgAnalysis: string, entryAt: string, vulnId: string, purl: string, state: string,
    justification: string | null, details: string | null, analyst: string, assessedAt: string, complete: boolean,
}

const props = defineProps<{ show: boolean, releaseUuid: string, componentName?: string, releaseVersion?: string }>()
const emit = defineEmits<{ 'update:show': [value: boolean], confirmed: [count: number] }>()

const INCOMPLETE_TEXT = 'Not complete: complete the organization-wide assessment, or assess the finding for this release'
const NONE_TEXT = 'No finding of this release rests on an organization-wide assessment.'

const notification = useNotification()
const entries = ref<OrgAssessmentToConfirm[]>([])
const selected = ref<string[]>([])
const loading = ref(false)
const sending = ref(false)
const refusal = ref<string | null>(null)

const keyOf = (e: OrgAssessmentToConfirm) => e.orgAnalysis + '|' + e.entryAt
const completeCount = computed(() => entries.value.filter(e => e.complete).length)
// FDAW-319: no count until a row is ticked; the button stays disabled at 0 (line 29)
const buttonText = computed(() => selected.value.length === 0
    ? 'Confirm for this release'
    : 'Confirm ' + selected.value.length + ' for this release')
const statement = computed(() => 'I confirm that each selected organization-wide assessment is true for '
    + (props.componentName ?? '') + ' ' + (props.releaseVersion ?? '')
    + '. ReARM records it as this release\'s assessment, under my name.')

async function load () {
    if (!props.releaseUuid) return
    loading.value = true
    try {
        const r = await graphqlClient.query({
            query: gql(ORG_ASSESSMENTS_TO_CONFIRM_QUERY),
            variables: { release: props.releaseUuid },
            fetchPolicy: 'no-cache',
        })
        entries.value = Array.isArray(r?.data?.orgAssessmentsToConfirm) ? r.data.orgAssessmentsToConfirm : []
    } catch (err) {
        entries.value = []
        refusal.value = graphqlRefusalText(err)
    } finally {
        selected.value = selected.value.filter(k => entries.value.some(e => e.complete && keyOf(e) === k))
        loading.value = false
    }
}

function toggle (e: OrgAssessmentToConfirm, on: boolean) {
    const k = keyOf(e)
    selected.value = on ? [...selected.value.filter(x => x !== k), k] : selected.value.filter(x => x !== k)
}

function selectAllComplete () {
    selected.value = entries.value.filter(e => e.complete).map(keyOf)
}

async function confirm () {
    const chosen = entries.value.filter(e => e.complete && selected.value.includes(keyOf(e)))
    if (chosen.length === 0) return
    sending.value = true
    refusal.value = null
    try {
        await graphqlClient.mutate({
            mutation: gql(CONFIRM_ORG_ASSESSMENTS_MUTATION),
            variables: {
                release: props.releaseUuid,
                confirmations: chosen.map(e => ({ orgAnalysis: e.orgAnalysis, entryAt: e.entryAt })),
            },
        })
        notification.success({
            content: (chosen.length === 1 ? '1 assessment' : chosen.length + ' assessments')
                + ' confirmed for this release. Rebuild the draft to use them.',
            duration: 5000,
        })
        selected.value = []
        emit('confirmed', chosen.length)
        emit('update:show', false)
    } catch (err) {
        refusal.value = graphqlRefusalText(err)
        await load()
    } finally {
        sending.value = false
    }
}

function onClose (value: boolean) {
    if (!value && sending.value) return
    emit('update:show', value)
}

watch(() => [props.show, props.releaseUuid], ([show]) => {
    if (show) {
        refusal.value = null
        selected.value = []
        load()
    }
}, { immediate: true })
</script>

<style scoped>
.entry { border-top: 1px solid rgba(128, 128, 128, 0.25); padding: 8px 0; }
.head { display: flex; gap: 8px; align-items: center; overflow-wrap: anywhere; }
.facts { margin: 4px 0; }
.incomplete { margin-top: 4px; font-style: italic; }
.statement { margin: 16px 0 8px; }
</style>
