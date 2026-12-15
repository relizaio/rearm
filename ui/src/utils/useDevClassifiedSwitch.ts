import { computed, ref, type ComputedRef, type Ref } from 'vue'
import { DevSwitchUnsupportedError } from './exportMetadataFallback'

/**
 * "Include components classified Dev" in the Export Release BOM dialog (FDAW-280 3.7), out of
 * ReleaseView.vue so a test can RUN it, as useFileComponentsSwitch does for the file switch: the
 * switch, whether this server can honour it, and what a refusal does to it. The document it sends
 * is chosen in useFileComponentsSwitch.exportReleaseSbom (includeDevClassified).
 */
export interface DevClassifiedSwitch {
    /** The switch, off by default and on every opening of the dialog. */
    includeDevClassified: Ref<boolean>
    /** This server rejected the document carrying the switch. */
    exportDevSwitchUnsupported: Ref<boolean>
    /** The switch can be offered: neither latch is set. */
    exportDevSwitchAvailable: ComputedRef<boolean>
    /** What the export and the score send: the switch, counted only where it can be honoured. */
    includeDevClassifiedRequested: ComputedRef<boolean>
    /** The dialog was (re)opened: the switch starts off. The latches stay. */
    reset: () => void
    /**
     * The export failed. When it failed because this server cannot include components classified
     * Dev, latch, turn the switch off and answer true: the caller shows the error and exports nothing.
     */
    latchRefusal: (err: any) => boolean
}

/**
 * @param metadataArgsUnsupported the dialog's latch for a server that rejected the per-export
 * metadata options: such a server predates the switch too, so the switch reads unavailable.
 */
export function useDevClassifiedSwitch (metadataArgsUnsupported: Ref<boolean>): DevClassifiedSwitch {
    const includeDevClassified = ref(false)
    const exportDevSwitchUnsupported = ref(false)
    const exportDevSwitchAvailable = computed((): boolean =>
        !metadataArgsUnsupported.value && !exportDevSwitchUnsupported.value)
    const includeDevClassifiedRequested = computed((): boolean =>
        includeDevClassified.value && exportDevSwitchAvailable.value)

    function reset (): void {
        includeDevClassified.value = false
    }

    function latchRefusal (err: any): boolean {
        if (!(err instanceof DevSwitchUnsupportedError)) return false
        // Not retried without the switch: that would quietly leave out the components the
        // operator asked to include. Latch and turn the switch off; the caller says why.
        exportDevSwitchUnsupported.value = true
        includeDevClassified.value = false
        return true
    }

    return {
        includeDevClassified,
        exportDevSwitchUnsupported,
        exportDevSwitchAvailable,
        includeDevClassifiedRequested,
        reset,
        latchRefusal
    }
}
