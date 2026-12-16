import { describe, it, expect, vi } from 'vitest'
import { DevSwitchUnsupportedError, FileSwitchUnsupportedError, exportWithMetadataFallback, supportMetadataArg } from './exportMetadataFallback'

const drift = (e: any) => e?.drift === true
const ok = (v: any) => () => Promise.resolve(v)
const boom = (e: any) => () => Promise.reject(e)

describe('sending the metadata flags to a backend that may not take them', () => {
    it('uses the full document and reports nothing when the server accepts it', async () => {
        const core = vi.fn()
        const r = await exportWithMetadataFallback({
            runFull: ok('FULL'), runCore: core, flagsUnsupported: false, isDriftError: drift })
        expect(r).toEqual({ data: 'FULL', usedCore: false, justDiscovered: false })
        expect(core).not.toHaveBeenCalled()
    })

    it('retries without the flags on a schema-drift rejection, and says it discovered that', async () => {
        const r = await exportWithMetadataFallback({
            runFull: boom({ drift: true }), runCore: ok('CORE'),
            flagsUnsupported: false, isDriftError: drift })
        expect(r).toEqual({ data: 'CORE', usedCore: true, justDiscovered: true })
    })

    // THE HIGHEST-VALUE CASE. The server refuses includeSupportMetadata=true on an org that has
    // the setting off, deliberately, because a document that silently came back without the
    // disclosure reads exactly like one where nothing was attested. Retrying that WITHOUT the
    // flag would produce precisely that document -- the refusal defeated by its own client.
    it('never retries a refusal that is not schema drift', async () => {
        const refusal = { drift: false, message: 'organization setting is DISABLED' }
        const core = vi.fn()
        await expect(exportWithMetadataFallback({
            runFull: boom(refusal), runCore: core,
            flagsUnsupported: false, isDriftError: drift })).rejects.toBe(refusal)
        expect(core).not.toHaveBeenCalled()
    })

    // The mutation also carries two ENUM arguments, which drift the same way. Latching on the
    // rejection alone would turn one unrelated bad request into flagless exports forever.
    it('does not claim discovery when the flagless retry fails too', async () => {
        const second = { drift: true, message: 'unknown enum value' }
        await expect(exportWithMetadataFallback({
            runFull: boom({ drift: true }), runCore: boom(second),
            flagsUnsupported: false, isDriftError: drift })).rejects.toBe(second)
    })

    // Once latched, every later export is flagless -- and must NOT re-announce it. Saying it
    // again on each export is noise; the form has to show it instead.
    it('goes straight to the flagless document once latched, silently', async () => {
        const full = vi.fn()
        const r = await exportWithMetadataFallback({
            runFull: full, runCore: ok('CORE'), flagsUnsupported: true, isDriftError: drift })
        expect(r).toEqual({ data: 'CORE', usedCore: true, justDiscovered: false })
        expect(full).not.toHaveBeenCalled()
    })
})

// The switch is not the argument. Which of the three values goes on the wire depends on
// whether the operator was ASKED, and the case with no switch is the one that is easy to send
// backwards: `false` there would claim a decision nobody made and would strip the marker that
// tells the reader why the document asserts nothing about support.
describe('the support-metadata argument', () => {
    it('sends the answer when the question was asked', () => {
        expect(supportMetadataArg(true, true)).toBe(true)
        expect(supportMetadataArg(true, false)).toBe(false)
    })

    // NULL, not false: the organization already decided, so this operator declined nothing.
    it('sends null, never false, when the question was never asked', () => {
        expect(supportMetadataArg(false, false)).toBeNull()
    })

    // A switch left on from a previous export on an org that then turned the setting off must
    // not leak an opt-in the operator can no longer see, nor an explicit decline they did not
    // make. Both collapse to "the organization decides".
    it('ignores a stale switch value when the question was never asked', () => {
        expect(supportMetadataArg(false, true)).toBeNull()
    })
})

// FDAW-280 D-8: a request to include the components classified Dev has no flagless equivalent.
// Retried as the core document it would export without them, and a CSV would not say so.
describe('the Dev switch (FDAW-280)', () => {
    it('throws DevSwitchUnsupportedError on a drift refusal and never sends the core document', async () => {
        const rejection = { drift: true }
        const core = vi.fn()
        const err = await exportWithMetadataFallback({
            runFull: boom(rejection), runCore: core, flagsUnsupported: false, isDriftError: drift,
            includeDevClassified: true }).catch(e => e)
        expect(err).toBeInstanceOf(DevSwitchUnsupportedError)
        expect(err.rejection).toBe(rejection)
        expect(err.message).toBe('This server cannot include components classified Dev in the export yet.'
            + ' Turn off "Include components classified Dev" to export without them.')
        expect(core).not.toHaveBeenCalled()
    })

    it('throws before sending anything once the metadata latch is set', async () => {
        const full = vi.fn()
        const core = vi.fn()
        await expect(exportWithMetadataFallback({
            runFull: full, runCore: core, flagsUnsupported: true, isDriftError: drift,
            includeDevClassified: true })).rejects.toBeInstanceOf(DevSwitchUnsupportedError)
        expect(full).not.toHaveBeenCalled()
        expect(core).not.toHaveBeenCalled()
    })

    it('is answered before the file switch when both are on', async () => {
        await expect(exportWithMetadataFallback({
            runFull: boom({ drift: true }), runCore: vi.fn(), flagsUnsupported: false, isDriftError: drift,
            includeDevClassified: true, excludeFileComponents: true })).rejects.toBeInstanceOf(DevSwitchUnsupportedError)
        await expect(exportWithMetadataFallback({
            runFull: vi.fn(), runCore: vi.fn(), flagsUnsupported: true, isDriftError: drift,
            includeDevClassified: true, excludeFileComponents: true })).rejects.toBeInstanceOf(DevSwitchUnsupportedError)
    })

    it('re-throws a failure that is not drift unchanged', async () => {
        const refusal = { drift: false, message: 'Not authorized' }
        const core = vi.fn()
        await expect(exportWithMetadataFallback({
            runFull: boom(refusal), runCore: core, flagsUnsupported: false, isDriftError: drift,
            includeDevClassified: true })).rejects.toBe(refusal)
        expect(core).not.toHaveBeenCalled()
    })

    it('with the switch off, a file switch refusal is still the file one', async () => {
        await expect(exportWithMetadataFallback({
            runFull: boom({ drift: true }), runCore: vi.fn(), flagsUnsupported: false, isDriftError: drift,
            includeDevClassified: false, excludeFileComponents: true })).rejects.toBeInstanceOf(FileSwitchUnsupportedError)
    })

    it('answers with the full document when the server accepts it', async () => {
        const r = await exportWithMetadataFallback({
            runFull: ok('FULL'), runCore: vi.fn(), flagsUnsupported: false, isDriftError: drift,
            includeDevClassified: true })
        expect(r).toEqual({ data: 'FULL', usedCore: false, justDiscovered: false })
    })
})
