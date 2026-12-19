import { describe, it, expect } from 'vitest'
import { ref } from 'vue'
import { useDevClassifiedSwitch } from './useDevClassifiedSwitch'
import { DevSwitchUnsupportedError, FileSwitchUnsupportedError } from './exportMetadataFallback'

/**
 * FDAW-280 U1: the Export Release BOM dialog's "Include components classified Dev" switch, run:
 * off by default, a reopening turns it off and keeps the latches, unavailable behind either latch,
 * and only a DevSwitchUnsupportedError latches it. Which document it sends is run in
 * useFileComponentsSwitch.spec.ts.
 */
describe('useDevClassifiedSwitch', () => {
    it('is off and available by default, and requests nothing', () => {
        const sw = useDevClassifiedSwitch(ref(false))

        expect(sw.includeDevClassified.value).toBe(false)
        expect(sw.exportDevSwitchUnsupported.value).toBe(false)
        expect(sw.exportDevSwitchAvailable.value).toBe(true)
        expect(sw.includeDevClassifiedRequested.value).toBe(false)
    })

    it('requests the components when on and available', () => {
        const sw = useDevClassifiedSwitch(ref(false))
        sw.includeDevClassified.value = true

        expect(sw.includeDevClassifiedRequested.value).toBe(true)
    })

    it('is unavailable, and requests nothing, while the metadata latch is set', () => {
        const metadataArgsUnsupported = ref(false)
        const sw = useDevClassifiedSwitch(metadataArgsUnsupported)
        sw.includeDevClassified.value = true

        metadataArgsUnsupported.value = true

        expect(sw.exportDevSwitchAvailable.value).toBe(false)
        expect(sw.includeDevClassifiedRequested.value).toBe(false)
    })

    it('latches a DevSwitchUnsupportedError: turns the switch off and makes it unavailable', () => {
        const sw = useDevClassifiedSwitch(ref(false))
        sw.includeDevClassified.value = true

        expect(sw.latchRefusal(new DevSwitchUnsupportedError({ drift: true }))).toBe(true)

        expect(sw.exportDevSwitchUnsupported.value).toBe(true)
        expect(sw.includeDevClassified.value).toBe(false)
        expect(sw.exportDevSwitchAvailable.value).toBe(false)
        sw.includeDevClassified.value = true
        expect(sw.includeDevClassifiedRequested.value).toBe(false)
    })

    it('leaves any other failure, the file switch refusal included, to the caller and the switch as it was', () => {
        const sw = useDevClassifiedSwitch(ref(false))
        sw.includeDevClassified.value = true

        for (const err of [new Error('Not authorized'), new FileSwitchUnsupportedError(), { drift: true }, undefined]) {
            expect(sw.latchRefusal(err)).toBe(false)
        }
        expect(sw.includeDevClassified.value).toBe(true)
        expect(sw.exportDevSwitchUnsupported.value).toBe(false)
        expect(sw.exportDevSwitchAvailable.value).toBe(true)
    })

    it('starts every opening with the switch off, and keeps the latch', () => {
        const sw = useDevClassifiedSwitch(ref(false))
        sw.latchRefusal(new DevSwitchUnsupportedError())
        sw.includeDevClassified.value = true

        sw.reset()

        expect(sw.includeDevClassified.value).toBe(false)
        expect(sw.exportDevSwitchUnsupported.value).toBe(true)
        expect(sw.exportDevSwitchAvailable.value).toBe(false)
    })
})
