<template>
    <div class="pattern-entries">
        <div v-for="text in patternStateTexts(view, withRegistryHashes)" :key="text" data-testid="pattern-state">{{ text }}</div>
        <div v-for="note in patternNotes(withRegistryHashes)" :key="note" data-testid="pattern-note"><CodeText :text="note" /></div>
        <div v-if="!entries.length" data-testid="no-patterns">No entries by package URL.</div>
        <div v-for="(e, n) in entries" :key="e.id" class="pattern-entry" data-testid="pattern">
            <template v-if="editable">
                <div class="pattern-controls">
                    <n-select :value="e.kind" class="pattern-kind" :options="KIND_OPTIONS" :disabled="disabled" :aria-label="`Entry by package URL ${n + 1}: comparison`"
                        data-testid="pattern-kind" @update:value="kind => compareBy(e, kind)" />
                    <n-input v-model:value="e.value" class="pattern-value" :disabled="disabled" :placeholder="e.kind === 'SUBSTRING' ? '@acme/' : 'pkg:npm/@acme/.*'"
                        :input-props="{ 'aria-label': `Entry by package URL ${n + 1}: value`, autocapitalize: 'off', spellcheck: false }" data-testid="pattern-value" />
                    <n-button :disabled="disabled" :aria-label="`Remove entry by package URL ${n + 1}`" data-testid="remove-pattern" @click="remove(e)">Remove</n-button>
                </div>
                <div class="text-muted" data-testid="pattern-hint">{{ KIND_HINT[e.kind] }}</div>
                <div v-if="e.kind === 'SUBSTRING'" class="pattern-effects">
                    <n-checkbox v-for="effect in effectsOffered(e.kind, withRegistryHashes)" :key="effect" :checked="e.effects.includes(effect)"
                        :disabled="disabled || !isEffectOpen(effect, view.enrichment)" data-testid="pattern-effect" @update:checked="on => act(e, effect, on)">{{ EFFECT_TEXT[effect] }}</n-checkbox>
                </div>
            </template>
            <div v-else data-testid="pattern-text">{{ patternText(e) }}</div>
            <!-- a regular expression has one place to act on, and who can only read has nothing to choose -->
            <template v-if="!editable || e.kind === 'REGEX'">
                <div v-for="effect in e.effects" :key="effect" data-testid="pattern-acts-on">{{ EFFECT_TEXT[effect] }}</div>
            </template>
            <n-alert v-if="refusalOf(e)" type="error" :show-icon="false" data-testid="pattern-refusal">{{ refusalOf(e) }}</n-alert>
            <template v-if="counted">
                <n-alert v-for="text in patternWarnings(counted, e)" :key="text" type="warning" :show-icon="false" data-testid="pattern-warning">{{ text }}</n-alert>
                <div v-for="text in patternMatchesTexts(counted, e)" :key="text" class="text-muted" data-testid="pattern-matches">{{ text }}</div>
            </template>
        </div>
    </div>
</template>

<script lang="ts" setup>
// The entries by package URL in the window of the package exclusions: each says how it is compared and where it acts. The
// window around it reads, counts and saves them.
import { NAlert, NButton, NCheckbox, NInput, NSelect } from 'naive-ui'
import {
    EFFECT_TEXT, KIND_HINT, KIND_OPTIONS, effectsOffered, isEffectOpen, patternAsSent, patternMatchesTexts, patternNotes, patternStateTexts, patternText,
    patternWarnings, type DraftPattern, type PackagePatternEffect, type PackagePatternKind, type PackagePatterns
} from '@/utils/packagePatterns'
import CodeText from './CodeText.vue'

const props = defineProps<{
    /** the list the window was opened on */
    view: PackagePatterns
    /** the answer the numbers are from */
    counted: PackagePatterns | null
    editable: boolean
    disabled: boolean
    /** whether registry hash lookups are something this installation can have, or an entry has them already */
    withRegistryHashes: boolean
}>()
const entries = defineModel<DraftPattern[]>('entries', { required: true })

const refusalOf = (e: DraftPattern) => (e.refused?.entry === patternAsSent(e) ? e.refused.text : null)

/** Another comparison has other effects, so the entry starts with those that somebody can switch on. */
function compareBy (e: DraftPattern, kind: PackagePatternKind) {
    e.kind = kind
    e.effects = effectsOffered(kind, props.withRegistryHashes).filter(x => isEffectOpen(x, props.view.enrichment))
}

function act (e: DraftPattern, effect: PackagePatternEffect, on: boolean) {
    e.effects = on ? [...e.effects, effect] : e.effects.filter(x => x !== effect)
}

function remove (entry: DraftPattern) {
    entries.value = entries.value.filter(e => e.id !== entry.id)
}
</script>

<style scoped>
.pattern-entries, .pattern-entry {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
}
.pattern-entry { gap: 4px; }
.pattern-controls {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
}
.pattern-kind {
    flex: 0 1 360px;
    min-width: 0;
}
.pattern-value {
    flex: 1 1 200px;
    min-width: 0;
}
.pattern-effects {
    display: flex;
    flex-wrap: wrap;
    gap: 4px 16px;
}
</style>
