<template>
    <!-- The label of a bulk free-text box (FDAW-171 3.2): its name, then a tag saying where its text goes. -->
    <span>{{ name }}
        <n-tag size="tiny" :type="bulkTextTagType(kind)" :bordered="false" style="margin-left: 6px;"
            data-testid="bulk-text-kind">{{ BULK_TEXT_TAG[kind] }}</n-tag>
    </span>
</template>

<script lang="ts" setup>
import { NTag } from 'naive-ui'
import { BULK_TEXT_TAG, bulkTextTagType } from '@/utils/bulkTextKinds'
import type { BulkTextKind } from '@/utils/bulkTextKinds'

defineProps<{ name: string, kind: BulkTextKind }>()
</script>
