import { describe, expect, it } from 'vitest'
import { dtrackProjectOf, dtrackProjectUuidsOf } from './dtrackScanState'

const URL = 'https://dtrack.example/projects/p-url'

describe('the Dependency-Track project of an artifact', () => {
    it('is the served project', () => {
        expect(dtrackProjectOf({ metrics: { dependencyTrackProject: 'p-1', dependencyTrackFullUri: URL } })).toBe('p-1')
    })

    it('is null without one, even when a URL is present', () => {
        expect(dtrackProjectOf({ metrics: { dependencyTrackProject: null, dependencyTrackFullUri: URL } })).toBeNull()
        expect(dtrackProjectOf({ metrics: null })).toBeNull()
        expect(dtrackProjectOf(undefined)).toBeNull()
    })

    it('is listed once per project, without artifacts that have none', () => {
        const of = (dependencyTrackProject: string | null) => ({ metrics: { dependencyTrackProject, dependencyTrackFullUri: URL } })
        expect(dtrackProjectUuidsOf([of('p-2'), of(null), of('p-1'), of('p-2'), {}])).toEqual(['p-2', 'p-1'])
    })
})
