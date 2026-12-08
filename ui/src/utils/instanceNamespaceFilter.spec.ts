import { describe, it, expect } from 'vitest'
import {
    ALL_NAMESPACES,
    ALL_NAMESPACES_LABEL,
    DEFAULT_NAMESPACE,
    NAMESPACE_FILTER_LABEL,
    NAMESPACE_FILTER_TABS,
    countText,
    filterByNamespace,
    isNamespaceSelected,
    keptNamespace,
    namespaceFilterLabel,
    namespaceFilterVisible,
    namespaceOptions
} from './instanceNamespaceFilter'

const INSTANCE_TYPES = ['STANDALONE_INSTANCE', 'CLUSTER_INSTANCE', 'CLUSTER']
const INSTANCE_TABS = ['instance', 'target-releases', 'deployed-releases', 'cd-failures', 'plan-history', 'actual-history']

describe('instance namespace filter: the rows (TPF-326)', () => {
    const rows = [
        { id: 1, namespace: 'a' },
        { id: 2, namespace: 'b' },
        { id: 3, namespace: 'ab' },
        { id: 4, namespace: 'A' },
        { id: 5 }
    ]

    it('T-3100 filterByNamespace keeps all rows without a selection and the exact namespace under one', () => {
        expect(filterByNamespace(rows, '').map((r) => r.id)).toEqual([1, 2, 3, 4, 5])
        expect(filterByNamespace(rows, ALL_NAMESPACES).map((r) => r.id)).toEqual([1, 2, 3, 4, 5])
        expect(filterByNamespace(rows, 'a').map((r) => r.id)).toEqual([1])
        expect(filterByNamespace(rows, 'zzz')).toEqual([])
        expect(filterByNamespace(null, 'a')).toEqual([])
        expect(filterByNamespace(undefined, '')).toEqual([])
        expect(filterByNamespace(null, '')).toEqual([])
    })
})

describe('instance namespace filter: the options (TPF-326)', () => {
    it('T-3101 namespaceOptions reads all four filtered lists, sorted after ALL and default', () => {
        const instance = {
            unmatchedReleases: [{ namespace: 'u-only' }, { namespace: 'default' }],
            releases: [{ namespace: 'r-only' }, { namespace: null }],
            deploymentFailures: [{ namespace: 'f-only' }, { namespace: '' }],
            targetReleases: [{ namespace: 't-only' }, { namespace: 'default' }],
            productPlans: [{ namespace: 'plan-only' }],
            properties: [{ namespace: 'prop-only' }]
        }
        const options = namespaceOptions(instance)
        expect(options.map((o) => o.key)).toEqual([ALL_NAMESPACES, DEFAULT_NAMESPACE, 'f-only', 'r-only', 't-only', 'u-only'])
        expect(options[0].label).toBe(ALL_NAMESPACES_LABEL)
        expect(options.slice(1).map((o) => o.label)).toEqual(['default', 'f-only', 'r-only', 't-only', 'u-only'])
        expect(namespaceOptions({}).map((o) => o.key)).toEqual([ALL_NAMESPACES, DEFAULT_NAMESPACE])
        expect(namespaceOptions(undefined).map((o) => o.key)).toEqual([ALL_NAMESPACES, DEFAULT_NAMESPACE])
    })

    it('T-3101 the order is by code unit, not by insertion or locale', () => {
        const instance = { releases: [{ namespace: 'b' }, { namespace: 'B' }, { namespace: 'a' }, { namespace: 'a-1' }] }
        expect(namespaceOptions(instance).map((o) => o.key)).toEqual([ALL_NAMESPACES, DEFAULT_NAMESPACE, 'B', 'a', 'a-1', 'b'])
    })
})

describe('instance namespace filter: the reset rule (TPF-326)', () => {
    const options = namespaceOptions({ releases: [{ namespace: 'a' }, { namespace: 'b' }] })

    it('T-3102 keptNamespace keeps an offered selection of the same instance only', () => {
        expect(keptNamespace('a', options, true)).toBe('a')
        expect(keptNamespace('gone', options, true)).toBe('')
        expect(keptNamespace('a', options, false)).toBe('')
        expect(keptNamespace('', options, true)).toBe('')
        expect(keptNamespace(ALL_NAMESPACES, options, true)).toBe(ALL_NAMESPACES)
        expect(keptNamespace(DEFAULT_NAMESPACE, options, true)).toBe(DEFAULT_NAMESPACE)
    })
})

describe('instance namespace filter: where it is shown (TPF-326)', () => {
    it('T-3103 namespaceFilterVisible is true for exactly the standalone instance on the three namespaced tabs', () => {
        const shown: string[] = []
        for (const type of INSTANCE_TYPES) {
            for (const tab of INSTANCE_TABS) {
                if (namespaceFilterVisible(type, tab)) shown.push(`${type}/${tab}`)
            }
        }
        expect(shown.sort()).toEqual([
            'STANDALONE_INSTANCE/cd-failures',
            'STANDALONE_INSTANCE/deployed-releases',
            'STANDALONE_INSTANCE/target-releases'
        ])
        expect(INSTANCE_TYPES.length * INSTANCE_TABS.length - shown.length).toBe(15)
        expect([...NAMESPACE_FILTER_TABS].sort()).toEqual(['cd-failures', 'deployed-releases', 'target-releases'])
        for (const tab of INSTANCE_TABS) {
            expect(namespaceFilterVisible(undefined, tab)).toBe(false)
            expect(namespaceFilterVisible(null, tab)).toBe(false)
        }
        expect(namespaceFilterVisible('STANDALONE_INSTANCE', 'unknown-tab')).toBe(false)
        expect(namespaceFilterVisible('STANDALONE_INSTANCE', undefined)).toBe(false)
    })
})

describe('instance namespace filter: texts and counts (TPF-326)', () => {
    it('T-3104 countText, namespaceFilterLabel and isNamespaceSelected', () => {
        expect(countText(5, 5, '')).toBe('5')
        expect(countText(5, 5, ALL_NAMESPACES)).toBe('5')
        expect(countText(2, 5, 'a')).toBe('2 of 5')
        expect(countText(5, 5, 'a')).toBe('5 of 5')
        expect(countText(0, 0, 'a')).toBe('0 of 0')

        expect(namespaceFilterLabel('')).toBe(ALL_NAMESPACES_LABEL)
        expect(namespaceFilterLabel(ALL_NAMESPACES)).toBe(ALL_NAMESPACES_LABEL)
        expect(namespaceFilterLabel('a')).toBe('a')

        expect(isNamespaceSelected('')).toBe(false)
        expect(isNamespaceSelected(ALL_NAMESPACES)).toBe(false)
        expect(isNamespaceSelected(null)).toBe(false)
        expect(isNamespaceSelected(undefined)).toBe(false)
        expect(isNamespaceSelected('a')).toBe(true)
    })

    it('T-3104 the texts are the design texts, plain ASCII', () => {
        expect(NAMESPACE_FILTER_LABEL).toBe('Filter By Namespace:')
        expect(ALL_NAMESPACES_LABEL).toBe('All namespaces')
        for (const text of [NAMESPACE_FILTER_LABEL, ALL_NAMESPACES_LABEL, ALL_NAMESPACES, DEFAULT_NAMESPACE, ...NAMESPACE_FILTER_TABS]) {
            expect(text).toMatch(/^[\x20-\x7E]+$/)
        }
    })
})
