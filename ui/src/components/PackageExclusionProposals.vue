<template>
    <div ref="root" class="exclusion-proposals" data-testid="exclusion-proposals">
        <h4 class="exclusion-proposals-title" tabindex="-1">Proposals from your own components and releases</h4>
        <div>{{ PROPOSALS_TEXT }}</div>
        <div v-if="proposalsNotAppliedText(state, usesInternal)" data-testid="proposals-not-applied">{{ proposalsNotAppliedText(state, usesInternal) }}</div>
        <div><n-button size="small" :loading="loading" :disabled="disabled || loading" data-testid="read-proposals" @click="read">{{ answer ? 'Look again' : 'Show proposals' }}</n-button></div>
        <div v-if="loadError" class="text-danger" data-testid="proposals-error">{{ loadError }}</div>
        <template v-else-if="answer">
            <div v-if="answer.state === 'NOT_COUNTED'" data-testid="proposals-not-counted">{{ PROPOSALS_NOT_COUNTED }}</div>
            <div v-else-if="!open.length" data-testid="no-proposals">{{ NO_PROPOSALS }}</div>
            <div v-for="p in open" :key="p.field + p.value" class="exclusion-proposal" data-testid="proposal">
                <div class="exclusion-proposal-text">
                    <strong data-testid="proposal-entry">{{ entryText(asEntry(p)) }}</strong>
                    <div>{{ proposalText(p) }}</div>
                    <!-- in a page of its own: the entries typed here are not saved yet -->
                    <div v-if="p.components.length">{{ p.ownCount > p.components.length ? 'Some of them: ' : 'Named by: ' }}<template v-for="(c, n) in p.components" :key="c.uuid">{{ n ? ', ' : '' }}<router-link
                        :to="{ name: c.type === 'PRODUCT' ? 'ProductsOfOrg' : 'ComponentsOfOrg', params: { orguuid: org, compuuid: c.uuid } }" target="_blank"
                        data-testid="proposal-component">{{ c.name || 'without a name' }}</router-link></template></div>
                </div>
                <n-button size="small" :disabled="disabled" :aria-label="`Add to the list: ${entryText(asEntry(p))}`" data-testid="add-proposal" @click="accept(p)">Add to the list</n-button>
            </div>
        </template>
    </div>
</template>

<script lang="ts" setup>
// What the organization's own components name as their package URL, proposed as entries by namespace or name. Nothing is
// worked out until it is asked for, and nothing is added by itself: an accepted proposal is an entry of the open window that
// is not saved yet.
import { computed, nextTick, ref, shallowRef } from 'vue'
import { NButton } from 'naive-ui'
import { readPackageExclusionProposals } from '@/utils/packageExclusionsApi'
import {
    NO_PROPOSALS, PROPOSALS_NOT_COUNTED, PROPOSALS_TEXT, entryText, isSameEntry, proposalText, proposalsNotAppliedText, type PackageExclusionDtrackState,
    type PackageExclusionInput, type PackageExclusionProposal, type PackageExclusionProposals
} from '@/utils/packageExclusions'

const props = defineProps<{
    org: string
    state: PackageExclusionDtrackState
    usesInternal: boolean
    /** the entries of the open window: what is among them is not proposed */
    entries: PackageExclusionInput[]
    disabled: boolean
}>()
const emit = defineEmits<{ accept: [entry: PackageExclusionInput] }>()

const root = ref<HTMLElement | null>(null)
const answer = shallowRef<PackageExclusionProposals | null>(null)
const loading = ref(false)
const loadError = ref('')

const asEntry = ({ field, match, value }: PackageExclusionProposal): PackageExclusionInput => ({ field, match, value, effects: ['NO_OUTSIDE_LOOKUP'] })
const open = computed(() => (answer.value?.proposals ?? []).filter(p => !props.entries.some(e => isSameEntry(e, asEntry(p)))))

async function read () {
    loading.value = true
    try {
        answer.value = await readPackageExclusionProposals(props.org)
        loadError.value = ''
    } catch (err) {
        console.error(err)
        loadError.value = 'Could not load the proposals.'
    } finally {
        loading.value = false
    }
}

/** The button goes with its proposal, so the focus moves on to the next one. */
function accept (p: PackageExclusionProposal) {
    const place = open.value.indexOf(p)
    emit('accept', asEntry(p))
    void nextTick(() => {
        const buttons = root.value?.querySelectorAll<HTMLElement>('[data-testid="add-proposal"]')
        const next = buttons?.[Math.min(place, buttons.length - 1)] ?? root.value?.querySelector<HTMLElement>('h4')
        next?.focus()
    })
}
</script>

<style scoped>
.exclusion-proposals {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
}
.exclusion-proposals-title {
    margin: 0;
    font-size: 1em;
    font-weight: 600;
}
.exclusion-proposal {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: flex-start;
    justify-content: space-between;
}
.exclusion-proposal-text {
    flex: 1 1 240px;
    min-width: 0;
}
</style>
