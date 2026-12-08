<template>
    <div class="instanceNamespaceFilter" data-testid="instance-namespace-filter">
        <span>{{ NAMESPACE_FILTER_LABEL }}&nbsp;</span>
        <n-dropdown trigger="hover" :options="options" @select="onSelect">
            <span class="clickable">
                <span data-testid="instance-namespace-filter-value">{{ namespaceFilterLabel(selected) }}</span>
                <Icon><CaretDownFilled/></Icon>
            </span>
        </n-dropdown>
    </div>
</template>

<script lang="ts">
export default {
    name: 'InstanceNamespaceFilter'
}
</script>
<script lang="ts" setup>
import { NDropdown } from 'naive-ui'
import { CaretDownFilled } from '@vicons/antd'
import { Icon } from '@vicons/utils'
import { NAMESPACE_FILTER_LABEL, namespaceFilterLabel, type NamespaceOption } from '@/utils/instanceNamespaceFilter'

defineProps<{
    options: NamespaceOption[]
    selected: string
}>()

const emit = defineEmits<{
    (e: 'update:selected', value: string): void
}>()

function onSelect (key: string) {
    emit('update:selected', key)
}
</script>

<style scoped lang="scss">
.instanceNamespaceFilter {
    display: flex;
    align-items: center;
    margin: 8px 0 4px;
}
</style>
