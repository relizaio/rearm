<template>
    <!-- Why a QUEUED task is not being taken, in the server's words (task TPF-390), and, for a person with write on
         the board while the same-agent rule bars the last sign-off's agent, the way past it with a required reason. -->
    <n-alert v-if="banner" type="info" title="Not being taken" data-testid="task-not-taken">
        <div class="ntmsg" data-testid="not-taken-message">{{ banner.message }}</div>
        <template v-if="offers">
            <n-button v-if="!formOpen" size="small" style="margin-top: 8px" data-testid="allow-same-agent"
                      @click="formOpen = true">{{ ALLOW_SAME_AGENT_LABEL }}</n-button>
            <div v-else class="ntform" data-testid="allow-same-agent-form">
                <growing-text-input v-model:value="reason" data-testid="allow-same-agent-reason"
                                    placeholder="Why the same agent may take it (required, recorded on the task)"/>
                <n-space style="margin-top: 8px">
                    <n-button size="small" type="primary" data-testid="allow-same-agent-send" :disabled="!payload"
                              @click="send">{{ ALLOW_SAME_AGENT_LABEL }}</n-button>
                    <n-button size="small" quaternary data-testid="allow-same-agent-cancel" @click="close">Cancel</n-button>
                </n-space>
            </div>
        </template>
    </n-alert>
    <div v-if="standing" class="ntallowed" data-testid="same-agent-standing">{{ standing }}</div>
</template>

<script lang="ts" setup>
import { computed, ref, watch } from 'vue'
import { NAlert, NButton, NSpace } from 'naive-ui'
import GrowingTextInput from './GrowingTextInput.vue'
import { ALLOW_SAME_AGENT_LABEL, allowSameAgentPayload, notTakenBanner, offersAllowSameAgent,
    standingAllowanceLine } from '@/utils/agentSameAgent'

const props = defineProps<{
    task: any
    /** BOARD_WRITE on the task's board: the allowance is offered. */
    canOperate?: boolean
}>()
const emit = defineEmits<{
    (e: 'allow-same-agent', p: { task: any, reason: string }): void
}>()

const banner = computed(() => notTakenBanner(props.task))
const offers = computed(() => offersAllowSameAgent(props.task, props.canOperate))
const standing = computed(() => standingAllowanceLine(props.task))
const formOpen = ref(false)
const reason = ref('')
const payload = computed(() => allowSameAgentPayload(props.task, reason.value))

function send () {
    if (payload.value) emit('allow-same-agent', payload.value)
}

function close () {
    formOpen.value = false
    reason.value = ''
}

watch(() => props.task?.uuid, close)
</script>

<style scoped lang="scss">
.ntmsg { white-space: pre-wrap; overflow-wrap: anywhere; }
.ntform { margin-top: 8px; }
.ntallowed { font-size: 12.5px; color: #2080f0; overflow-wrap: anywhere; }
</style>
