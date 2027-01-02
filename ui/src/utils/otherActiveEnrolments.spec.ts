import { describe, expect, it } from 'vitest'
import { otherActiveEnrolments, type EnrolledKey } from './otherActiveEnrolments'

const FULL = '0123456789ABCDEF01234567FEDCBA9876543210'
const ID = 'FEDCBA9876543210'
const OTHER_ID = '1111222233334444'
const LONG = 'AAAABBBBCCCCDDDD' + '0'.repeat(32) + '9999888877776666'

const key = (uuid: string, fingerprint: string, more: Partial<EnrolledKey> = {}): EnrolledKey =>
    ({ uuid, format: 'GPG', fingerprint, pubKey: `text of ${uuid}`, revokedAt: null, ...more })

/** The uuids found for the first key among all of them. */
const found = (...keys: EnrolledKey[]) => otherActiveEnrolments(keys[0], keys).map(k => k.uuid)

describe('otherActiveEnrolments', () => {
    it('finds the key id for the full fingerprint and the other way round', () => {
        expect(found(key('a', FULL), key('b', ID))).toEqual(['b'])
        expect(found(key('a', ID), key('b', FULL))).toEqual(['b'])
    })

    it('does not count spaces and small letters', () => {
        expect(found(key('a', ID), key('b', '0123 4567 89ab cdef 0123  4567 fedc ba98 7654 3210'))).toEqual(['b'])
        expect(found(key('a', ID.toLowerCase()), key('b', ID))).toEqual(['b'])
    })

    it('finds a fingerprint of 64 hex by its first 16', () => {
        expect(found(key('a', LONG), key('b', 'AAAABBBBCCCCDDDD'))).toEqual(['b'])
        expect(found(key('a', 'AAAABBBBCCCCDDDD'), key('b', LONG))).toEqual(['b'])
        expect(found(key('a', LONG), key('b', '9999888877776666'))).toEqual([])
    })

    it('finds the id of a subkey when the key text is the same', () => {
        expect(found(key('a', ID, { pubKey: 'one text' }), key('b', OTHER_ID, { pubKey: ' one text\n' }))).toEqual(['b'])
        expect(found(key('a', ID), key('b', OTHER_ID))).toEqual([])
    })

    it('finds several, in the order of the list', () => {
        expect(found(key('a', ID), key('b', FULL), key('c', OTHER_ID), key('d', FULL.toLowerCase()))).toEqual(['b', 'd'])
    })

    it('leaves out the key itself, a revoked one, another key and SSH', () => {
        expect(found(key('a', ID))).toEqual([])
        expect(found(key('a', ID), key('b', FULL, { revokedAt: '2026-12-01T10:00:00Z' }))).toEqual([])
        expect(found(key('a', ID), key('b', OTHER_ID))).toEqual([])
        expect(found(key('a', ID), key('b', ID, { format: 'SSH' }))).toEqual([])
        expect(found(key('a', 'SHA256:one', { format: 'SSH', pubKey: 'x' }), key('b', 'SHA256:one', { format: 'SSH', pubKey: 'x' }))).toEqual([])
    })

    it('does not take empty values for the same key', () => {
        expect(found(key('a', '', { pubKey: null }), key('b', '', { pubKey: '' }), key('c', ID, { pubKey: null }))).toEqual([])
    })
})
