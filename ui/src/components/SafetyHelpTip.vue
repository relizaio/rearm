<template>
    <n-tooltip trigger="manual" :show="shown" :style="HELP_TOOLTIP_STYLE" :data-safety-help-box="contentId"
        @pointerenter="onBoxPointerenter" @pointerleave="onBoxPointerleave">
        <template #trigger>
            <span ref="wrapperRef" data-testid="safety-help-trigger" class="safety-help-trigger" tabindex="0" role="button"
                :style="TRIGGER_STYLE" :aria-expanded="shown ? 'true' : 'false'" :aria-describedby="shown ? contentId : undefined"
                @pointerenter="onTriggerPointerenter" @pointerleave="onTriggerPointerleave" @click="togglePinned"
                @keydown="onTriggerKeydown"><slot name="trigger" /></span>
        </template>
        <div :id="contentId" :style="HELP_CONTENT_STYLE"><slot /></div>
    </n-tooltip>
</template>

<script lang="ts">
export default {
    name: 'SafetyHelpTip'
}
</script>
<script lang="ts" setup>
// A help tooltip of the Safety Context tab (SAFE-82). naive-ui's hover trigger closes on the compatibility
// mouseleave a tap sends, so the tooltip runs in manual mode and this component decides when it shows:
// a mouse hovers it (pointer events of type mouse only), a click, tap, Enter or Space pins it, and a pinned
// help closes on a second toggle, a press or focus outside the trigger and the box, or Escape.
import { computed, onBeforeUnmount, ref, useId, watch } from 'vue'
import { NTooltip } from 'naive-ui'
import {
    HELP_CONTENT_STYLE, HELP_HOVER_DELAY_MS, HELP_HOVER_HIDE_MS, HELP_TOOLTIP_STYLE, MOUSE_POINTER_TYPE
} from './safetyHelpStyle'

const TRIGGER_STYLE = 'display: inline-block; cursor: help;'
const BOX_ATTRIBUTE = 'data-safety-help-box'

const contentId = useId()
const wrapperRef = ref<HTMLElement | null>(null)
const hovered = ref(false)
const pinned = ref(false)
const shown = computed(() => pinned.value || hovered.value)

let showTimer: ReturnType<typeof setTimeout> | null = null
let hideTimer: ReturnType<typeof setTimeout> | null = null

function clearShowTimer () {
    if (showTimer !== null) {
        clearTimeout(showTimer)
        showTimer = null
    }
}

function clearHideTimer () {
    if (hideTimer !== null) {
        clearTimeout(hideTimer)
        hideTimer = null
    }
}

function isMouse (e: PointerEvent): boolean {
    return e.pointerType === MOUSE_POINTER_TYPE
}

function onTriggerPointerenter (e: PointerEvent) {
    if (!isMouse(e)) return
    clearHideTimer()
    if (hovered.value || showTimer !== null) return
    showTimer = setTimeout(() => {
        showTimer = null
        hovered.value = true
    }, HELP_HOVER_DELAY_MS)
}

function startLeave () {
    if (showTimer !== null) {
        clearShowTimer()
        return
    }
    if (hideTimer !== null) return
    hideTimer = setTimeout(() => {
        hideTimer = null
        hovered.value = false
    }, HELP_HOVER_HIDE_MS)
}

function onTriggerPointerleave (e: PointerEvent) {
    if (isMouse(e)) startLeave()
}

// The box keeps a hovered help alive, as naive-ui's keep-alive on hover does; it never opens one by itself.
function onBoxPointerenter (e: PointerEvent) {
    if (isMouse(e)) clearHideTimer()
}

function onBoxPointerleave (e: PointerEvent) {
    if (isMouse(e)) startLeave()
}

function togglePinned () {
    pinned.value = !pinned.value
}

function onTriggerKeydown (e: KeyboardEvent) {
    if (e.key === 'Enter') {
        togglePinned()
    } else if (e.key === ' ') {
        e.preventDefault()
        togglePinned()
    }
}

function closeAll () {
    pinned.value = false
    hovered.value = false
    clearShowTimer()
    clearHideTimer()
}

// Inside means in the trigger wrapper or in this help's own box (the popover body carries the content id).
function isInside (target: EventTarget | null): boolean {
    if (!(target instanceof Element)) return false
    if (wrapperRef.value?.contains(target)) return true
    return target.closest(`[${BOX_ATTRIBUTE}]`)?.getAttribute(BOX_ATTRIBUTE) === contentId
}

function onDocumentPointerdown (e: PointerEvent) {
    if (!isInside(e.target)) closeAll()
}

// Focus that moves to another element closes a pinned help; focus that goes to the page body or to
// nothing (a tap on the box, the window losing focus) is left to the press and Escape rules.
function onDocumentFocusin (e: FocusEvent) {
    const target = e.target
    if (!(target instanceof Element)) return
    if (target === document.body || target === document.documentElement) return
    if (!isInside(target)) pinned.value = false
}

function onDocumentKeydown (e: KeyboardEvent) {
    if (e.key === 'Escape') closeAll()
}

function addPinnedListeners () {
    document.addEventListener('pointerdown', onDocumentPointerdown, true)
    document.addEventListener('focusin', onDocumentFocusin, true)
}

function removePinnedListeners () {
    document.removeEventListener('pointerdown', onDocumentPointerdown, true)
    document.removeEventListener('focusin', onDocumentFocusin, true)
}

watch(pinned, (now) => {
    if (now) addPinnedListeners()
    else removePinnedListeners()
})

watch(shown, (now) => {
    if (now) document.addEventListener('keydown', onDocumentKeydown)
    else document.removeEventListener('keydown', onDocumentKeydown)
})

onBeforeUnmount(() => {
    removePinnedListeners()
    document.removeEventListener('keydown', onDocumentKeydown)
    clearShowTimer()
    clearHideTimer()
})
</script>
