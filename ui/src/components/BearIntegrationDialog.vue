<template>
    <n-modal v-model:show="show" preset="dialog" :show-icon="false">
        <n-card style="width: 600px; max-width: 100%;" size="huge" :title="isExisting ? 'Edit BEAR Integration' : 'Add BEAR Integration'" :bordered="false" role="dialog" aria-modal="true" data-testid="bear-dialog">
            <n-alert v-if="changedText" type="warning" :show-icon="false" class="bear-dialog-line" data-testid="bear-changed">{{ changedText }}</n-alert>
            <n-spin v-if="mode === 'READING'" size="small" data-testid="bear-reading" />
            <n-alert v-else-if="mode === 'UNREAD'" type="error" :show-icon="false" data-testid="bear-unread">
                {{ UNREAD_TEXT }}
                <div><n-button size="small" data-testid="bear-retry" @click="readAgain">Try again</n-button></div>
            </n-alert>
            <n-form v-else>
                <n-form-item v-if="mode === 'OLDER' && isExisting" label="Update Mode">
                    <n-checkbox v-model:checked="form.updateSkipPatternsOnly" data-testid="bear-patterns-only">
                        Update skip patterns only (don't modify URI/API Key)
                    </n-checkbox>
                </n-form-item>
                <template v-if="!isPatternsOnly">
                    <n-form-item label="BEAR URI">
                        <n-input v-model:value="form.uri" required placeholder="Enter BEAR URI" data-testid="bear-uri" />
                    </n-form-item>
                    <n-form-item label="API Key">
                        <n-input type="password" v-model:value="form.apiKey" required placeholder="Enter BEAR API Key" data-testid="bear-key" />
                    </n-form-item>
                </template>
                <div v-if="mode === 'EXISTING'" class="bear-dialog-line" data-testid="bear-patterns-moved">{{ SKIP_PATTERNS_MOVED }} {{ EXCLUSIONS_PLACE }}</div>
                <template v-else>
                    <n-form-item label="Skip Patterns" :show-feedback="mode === 'OLDER'" data-testid="bear-patterns">
                        <n-dynamic-input v-model:value="form.skipPatterns" placeholder="Enter skip pattern" />
                    </n-form-item>
                    <div v-if="mode === 'FIRST'" class="bear-dialog-line bear-dialog-hint text-muted" data-testid="bear-patterns-hint"><CodeText :text="FIRST_PATTERNS_HINT" /></div>
                </template>
                <n-space>
                    <n-button type="success" :loading="sending" :disabled="sending || isIncomplete" data-testid="bear-submit" @click="submit">Submit</n-button>
                    <n-button type="error" :disabled="sending" data-testid="bear-reset" @click="start">Reset</n-button>
                </n-space>
            </n-form>
        </n-card>
    </n-modal>
</template>

<script setup lang="ts">
// The connection to the enrichment service (BEAR). Its skip patterns are entered here once, with the first connection,
// because SBOMs are enriched from the moment it is there; afterwards they are entries of the package exclusions, and this
// dialog neither shows nor sends them. What the page knows of the connection can be old or not read at all, so the server is
// asked when the dialog opens and again before anything is sent.
import { computed, ref, watch } from 'vue'
import gql from 'graphql-tag'
import { NAlert, NButton, NCard, NCheckbox, NDynamicInput, NForm, NFormItem, NInput, NModal, NSpace, NSpin, useNotification } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import { parseGraphQLError } from '@/utils/graphqlErrorText'
import { readPackagePatterns } from '@/utils/packageExclusionsApi'
import { EXCLUSIONS_PLACE, SKIP_PATTERNS_MOVED } from '@/utils/packagePatterns'
import CodeText from './CodeText.vue'

interface BearConnection { uri?: string | null, configured: boolean, skipPatterns?: string[] | null }
/** FIRST: no connection yet. OLDER: a backend without the entries by package URL, whose patterns are edited here. */
type Mode = 'READING' | 'UNREAD' | 'FIRST' | 'EXISTING' | 'OLDER'

const props = defineProps<{
    org: string
    /** the connection as the page has read it; null when it has not */
    connection: BearConnection | null
}>()
const show = defineModel<boolean>('show', { required: true })
const emit = defineEmits<{
    saved: [connection: BearConnection]
    /** what the page has read of the connection is no longer so */
    outdated: []
}>()

const UNREAD_TEXT = 'Whether enrichment is set up for this organization could not be read, so nothing can be saved here now.'
const FIRST_PATTERNS_HINT = 'A package whose package URL contains one of these texts is not sent to the enrichment service. Letter case is ignored. The package '
    + 'URL is compared as the SBOM writes it: for an npm scope enter both `@acme/` and `%40acme/`. Enter your private packages now: enrichment begins with '
    + 'the connection, also for SBOMs that are stored already. Afterwards these patterns are edited under Package exclusions.'
const MADE_TEXT = 'The enrichment service was connected by somebody else since this dialog was opened. Nothing was saved. Submit replaces the address and the key; '
    + 'the skip patterns stay as they are stored, and the ones typed here are not used.'
const GONE_TEXT = 'The connection was deleted since this dialog was opened, and its skip patterns with it. Nothing was saved. Enter the skip patterns before you submit.'
const CHANGED_TEXT = 'The connection is edited in another way than when this dialog was opened. Nothing was saved. Check the form and submit again.'

const notification = useNotification()
const mode = ref<Mode>('READING')
const changedText = ref('')
const sending = ref(false)
const form = ref({ uri: '', apiKey: '', skipPatterns: [] as string[], updateSkipPatternsOnly: false })
let newestRead = 0

const isExisting = computed(() => mode.value === 'EXISTING' || (mode.value !== 'FIRST' && !!props.connection?.configured))
const isPatternsOnly = computed(() => mode.value === 'OLDER' && isExisting.value && form.value.updateSkipPatternsOnly)
/** The server stores what it gets, also an empty key in place of the one that works. */
const isIncomplete = computed(() => mode.value !== 'OLDER' && !(form.value.uri.trim() && form.value.apiKey))

function start () {
    form.value = {
        uri: props.connection?.uri || '',
        apiKey: '',
        skipPatterns: [...props.connection?.skipPatterns ?? []],
        updateSkipPatternsOnly: !!props.connection?.configured
    }
    // these are not for this form to show
    if (mode.value !== 'OLDER') form.value.skipPatterns = []
}

watch(show, async isShown => {
    if (!isShown) return
    changedText.value = ''
    await readAgain()
    start()
}, { immediate: true })

/** The page has read the connection again because the dialog found it to be out of date. */
watch(() => props.connection, connection => {
    // its patterns are in this form, and an old list would replace the stored one
    if (mode.value === 'OLDER') start()
    else if (!form.value.uri) form.value.uri = connection?.uri || ''
})

async function readMode (): Promise<Mode> {
    try {
        const { enrichment } = await readPackagePatterns(props.org)
        return enrichment === 'READY' ? 'EXISTING' : enrichment === 'NOT_SET_UP' ? 'FIRST' : 'UNREAD'
    } catch (err) {
        if (isSchemaDriftError(err)) return 'OLDER'
        console.error(err)
        return 'UNREAD'
    }
}

function take (now: Mode) {
    mode.value = now
    if ((now === 'EXISTING' && !props.connection?.configured) || (now === 'FIRST' && props.connection?.configured)) emit('outdated')
}

async function readAgain () {
    const read = ++newestRead
    mode.value = 'READING'
    const now = await readMode()
    if (read === newestRead) take(now)
}

async function submit () {
    sending.value = true
    changedText.value = ''
    try {
        const now = await readMode()
        if (now !== mode.value) {
            const was = mode.value
            take(now)
            if (now === 'OLDER') {
                start()
                emit('outdated')
            }
            changedText.value = now === 'UNREAD' ? '' : was === 'FIRST' && now === 'EXISTING' ? MADE_TEXT : was === 'EXISTING' && now === 'FIRST' ? GONE_TEXT : CHANGED_TEXT
            return
        }
        emit('saved', isPatternsOnly.value ? await savePatterns() : await saveConnection())
        notification.success({ content: isPatternsOnly.value ? 'BEAR skip patterns updated.' : 'BEAR integration configured.', meta: 'Success', duration: 3500, keepAliveOnHover: true })
        form.value.apiKey = ''
        show.value = false
    } catch (err: any) {
        notification.error({ content: parseGraphQLError(err.message), meta: 'Error', duration: 3500, keepAliveOnHover: true })
    } finally {
        sending.value = false
    }
}

async function saveConnection (): Promise<BearConnection> {
    const { uri, apiKey, skipPatterns } = form.value
    const typed = skipPatterns.filter(p => p?.trim())
    const resp = await graphqlClient.mutate<any>({
        mutation: gql`
            mutation setBearIntegration($org: ID!, $uri: String!, $apiKey: String!, $skipPatterns: [String]) {
                setBearIntegration(org: $org, uri: $uri, apiKey: $apiKey, skipPatterns: $skipPatterns) {
                    uri configured skipPatterns
                }
            }`,
        // without patterns the server keeps the stored ones; an empty list would clear them
        variables: { org: props.org, uri, apiKey, ...(mode.value === 'OLDER' ? { skipPatterns } : mode.value === 'FIRST' && typed.length ? { skipPatterns: typed } : {}) }
    })
    return resp.data?.setBearIntegration ?? props.connection
}

async function savePatterns (): Promise<BearConnection> {
    const resp = await graphqlClient.mutate<any>({
        mutation: gql`
            mutation updateBearSkipPatterns($org: ID!, $skipPatterns: [String]) {
                updateBearSkipPatterns(org: $org, skipPatterns: $skipPatterns) {
                    uri configured skipPatterns
                }
            }`,
        variables: { org: props.org, skipPatterns: form.value.skipPatterns }
    })
    return resp.data?.updateBearSkipPatterns ?? props.connection
}
</script>

<style scoped>
.bear-dialog-line {
    margin-bottom: 16px;
    overflow-wrap: anywhere;
}
.bear-dialog-hint { margin-top: 8px; }
</style>
