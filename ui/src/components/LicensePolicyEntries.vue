<template>
    <div>
        <n-input v-model:value="filter" size="small" clearable placeholder="Filter licenses" data-testid="license-entries-filter" />
        <n-data-table class="entries" size="small" virtual-scroll
            :max-height="320" :min-row-height="40" :scroll-x="hasMarks ? 700 : editable ? 480 : 360" :columns="columns" :data="rows"
            :row-key="licenseKey" :pagination="false" data-testid="license-entries" />
    </div>
</template>

<script lang="ts" setup>
// The entries of a license policy with a filter: read only, or with a disposition to choose and a remove button.
import { computed, h, ref } from 'vue'
import { NButton, NDataTable, NInput, NSelect, NTag, type DataTableColumns } from 'naive-ui'
import { MARK_TEXT, licenseKey, type LicenseMarks } from '@/utils/licenseImport'
import { DISPOSITION_TEXT, KIND_TEXT, type LicenseDisposition, type LicensePolicyEntry } from '@/utils/licensePolicy'

const props = defineProps<{
    entries: LicensePolicyEntry[]
    editable?: boolean
    /** what an import did to an entry, by licenseKey */
    marks?: LicenseMarks
}>()
const emit = defineEmits<{
    (e: 'dispose', entry: LicensePolicyEntry, disposition: LicenseDisposition): void
    (e: 'remove', entry: LicensePolicyEntry): void
}>()

const DISPOSITION_OPTIONS = Object.entries(DISPOSITION_TEXT).map(([value, label]) => ({ value, label }))

const filter = ref('')
const rows = computed(() => {
    const wanted = filter.value.trim().toLowerCase()
    return wanted ? props.entries.filter(e => e.value.toLowerCase().includes(wanted)) : props.entries
})

/** The text beside an entry; that it is reported today, or was a name, is said only as long as the entry allows the license. */
function markOf (e: LicensePolicyEntry): string | null {
    const mark = props.marks?.[licenseKey(e)]
    return mark && (mark === 'CONFLICT' || e.disposition === 'ALLOWED') ? MARK_TEXT[mark] : null
}

const hasMarks = computed(() => Object.keys(props.marks ?? {}).length > 0)

const columns = computed<DataTableColumns<LicensePolicyEntry>>(() => [
    { title: 'License', key: 'value', ellipsis: { tooltip: true } },
    ...(hasMarks.value
        ? [{ title: 'Import', key: 'mark', width: 220, render: (e: LicensePolicyEntry) => markOf(e)
            && h(NTag, { size: 'small', type: 'warning', 'data-testid': 'entry-mark' }, { default: () => markOf(e) }) }]
        : []),
    { title: 'Kind', key: 'kind', width: 90, render: e => KIND_TEXT[e.kind] ?? e.kind },
    { title: 'Disposition', key: 'disposition', width: 140, render: e => props.editable
        ? h(NSelect, { size: 'small', value: e.disposition, options: DISPOSITION_OPTIONS, 'onUpdate:value': (d: LicenseDisposition) => emit('dispose', e, d) })
        : DISPOSITION_TEXT[e.disposition] ?? e.disposition },
    ...(props.editable
        ? [{ title: '', key: 'remove', width: 90, render: (e: LicensePolicyEntry) => h(NButton,
            { size: 'small', 'aria-label': `Remove ${e.value}`, 'data-testid': 'remove-entry', onClick: () => emit('remove', e) },
            { default: () => 'Remove' }) }]
        : [])
])
</script>

<style scoped>
.entries { margin-top: 8px; }
</style>
