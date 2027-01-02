<template>
    <section v-for="l in lists" :key="l.id" class="not-scanned-section" :data-testid="'artifact-scan-status-' + l.id">
        <h4 class="not-scanned-heading">{{ l.title }}</h4>
        <p v-if="l.intro.length">{{ l.intro.join(' ') }}</p>
        <!-- up to 50 entries: the list scrolls, also with the keyboard -->
        <ul v-if="l.rows.length" class="not-scanned-entries" tabindex="0" :aria-label="l.title">
            <li v-for="r in l.rows" :key="r.key" data-testid="artifact-scan-status-not-scanned-entry">
                <code>{{ r.component }}</code>
                <div v-if="r.what">{{ r.what }}</div>
                <div>{{ r.reason }}</div>
                <div class="not-scanned-dates">{{ r.dates }}</div>
            </li>
        </ul>
        <p v-if="l.cutOff" :data-testid="'artifact-scan-status-' + l.id + '-cut-off'">{{ l.cutOff }}</p>
        <p v-if="l.outro.length">{{ l.outro.join(' ') }}</p>
    </section>
</template>

<script setup lang="ts">
/** The components of an SBOM that Dependency-Track was not sent, or not in full, with the reason of each. Nothing without one. */
import { computed } from 'vue'
import { notScannedLists, type ComponentsNotScannedOfStatus } from '@/utils/componentsNotScanned'

const props = defineProps<{ status: ComponentsNotScannedOfStatus }>()
const lists = computed(() => notScannedLists(props.status))
</script>

<style scoped>
.not-scanned-section {
    margin: 12px 0;
    overflow-wrap: anywhere;
}
.not-scanned-section p { margin: 4px 0; }
.not-scanned-heading { margin: 0; font-weight: 600; }
.not-scanned-entries {
    max-height: 400px;
    overflow-y: auto;
    margin: 6px 0;
    padding: 8px 8px 0 26px;
    /* shows that there is more to scroll to */
    border: 1px solid #e0e0e6;
    border-radius: 3px;
}
.not-scanned-entries li { margin-bottom: 8px; }
.not-scanned-dates { color: #666; font-size: 12px; }
</style>
