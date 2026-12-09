import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Wiring guard for the one namespace filter of the instance view (TPF-326). InstanceView is never
 * mounted in tests, so this reads its source (comments stripped), the instanceViewPostureWiring.spec.ts
 * idiom; the rules themselves run in utils/instanceNamespaceFilter.spec.ts and the control in
 * InstanceNamespaceFilter.spec.ts. Every cut is first shown to be non-empty and to hold a known
 * positive, so a cut that found nothing cannot pass a negative.
 */
const source = readFileSync(fileURLToPath(new URL('./InstanceView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const template = descriptor.template!.content.replace(/<!--[\s\S]*?-->/g, '')

const FILTER_TAG = /<instance-namespace-filter[\s>/]/g
const FIRST_PANEL_MARKER = `v-if="activeTab === 'instance'"`
/** An assignment to the selection: `selectedNamespace =` or `selectedNamespace.value =`, not a comparison. */
const ASSIGNS_SELECTION = /\bselectedNamespace(\.value)?\s*=(?!=)/

function count (haystack: string, pattern: RegExp): number {
    return (haystack.match(pattern) || []).length
}

/** From an opening bracket at `open`, the text up to and including its matching closer. */
function balanced (text: string, open: number, opener: string, closer: string): string {
    if (open < 0 || text[open] !== opener) return ''
    let depth = 0
    for (let i = open; i < text.length; i++) {
        if (text[i] === opener) depth++
        else if (text[i] === closer && --depth === 0) return text.slice(open, i + 1)
    }
    return ''
}

/** The whole `<div ...>...</div>` element whose opening tag contains `at`, nested divs counted. */
function divAt (at: number): string {
    const start = template.lastIndexOf('<div', at)
    if (at < 0 || start < 0) return ''
    const tags = /<div[\s>]|<\/div>/g
    tags.lastIndex = start
    let depth = 0
    for (let m = tags.exec(template); m; m = tags.exec(template)) {
        depth += m[0] === '</div>' ? -1 : 1
        if (depth === 0) return template.slice(start, m.index + m[0].length)
    }
    return ''
}

/** The panel of one tab: the div whose opening tag carries `v-if="activeTab === '<tab>'`. */
function panel (tab: string): string {
    return divAt(template.indexOf(`<div v-if="activeTab === '${tab}'`))
}

/** The statement `const <name> ... = computed(...)`, up to the closing parenthesis of `computed(`. */
function computedStatement (name: string): string {
    const start = script.search(new RegExp(`\\bconst ${name}\\b`))
    if (start < 0) return ''
    const call = script.indexOf('computed(', start)
    if (call < 0) return ''
    const body = balanced(script, call + 'computed'.length, '(', ')')
    return body ? script.slice(start, call + 'computed'.length + body.length) : ''
}

/** The text of `const <name> = [async] function (...) { ... }` or `function <name>(...) { ... }`. */
function functionBody (name: string): string {
    const start = script.search(new RegExp(`(const ${name} = (async )?function\\b|function ${name}\\s*\\()`))
    if (start < 0) return ''
    const body = balanced(script, script.indexOf('{', start), '{', '}')
    return body ? script.slice(start, script.indexOf('{', start) + body.length) : ''
}

/** The text of the watcher on the tab query parameter, `watch(() => route.query.instTab, ...)`. */
function tabWatcher (): string {
    const start = script.indexOf('watch(() => route.query.instTab')
    return start < 0 ? '' : 'watch' + balanced(script, start + 'watch'.length, '(', ')')
}

/** The opening tag of an element plus its text up to its own closing `</span>`, for a test id. */
function spanWithTestId (testId: string): string {
    const at = template.indexOf(`data-testid="${testId}"`)
    if (at < 0) return ''
    const start = template.lastIndexOf('<span', at)
    const end = template.indexOf('</span>', at)
    return start < 0 || end < 0 ? '' : template.slice(start, end + '</span>'.length)
}

const FILTERED_PANELS = [
    { tab: 'target-releases', title: 'Individual Target Releases:' },
    { tab: 'deployed-releases', title: 'Deployed Component Releases:' },
    { tab: 'cd-failures', title: 'Deployment Failures:' }
]
/** The computed lists that may read the selection; child 2 replaces two of them by deployedTab. */
const REQUIRED_LISTS = ['targetIndividualReleases', 'filteredDeploymentFailures']
const OPTIONAL_LISTS = ['deployedReleases', 'filteredUnmatchedReleases', 'deployedTab']

function filteredLists (): { name: string, text: string }[] {
    return [...REQUIRED_LISTS, ...OPTIONAL_LISTS]
        .filter((name) => REQUIRED_LISTS.includes(name) || new RegExp(`\\bconst ${name}\\b`).test(script))
        .map((name) => ({ name, text: computedStatement(name) }))
}

describe('InstanceView has one namespace filter, above the panels (TPF-326)', () => {
    it('T-3106 one filter tag, between the tab bar and the first panel, bound to the one selection', () => {
        expect(count(template, FILTER_TAG)).toBe(1)
        const tagAt = template.search(FILTER_TAG)
        const tag = template.slice(tagAt, template.indexOf('>', tagAt) + 1)
        expect(tag).toContain('v-if="namespaceFilterShown"')
        expect(tag).toContain('v-model:selected="selectedNamespace"')
        expect(tag).toContain(':options="namespaceFilterOptions"')

        const tabBarAt = template.indexOf('class="subtab-bar"')
        const tabBar = divAt(tabBarAt)
        expect(tabBar).toContain('data-testid="instance-tab-cd-failures"')
        const tabBarEnd = template.indexOf(tabBar) + tabBar.length
        const firstPanelAt = template.indexOf(FIRST_PANEL_MARKER)
        expect(firstPanelAt).toBeGreaterThan(tabBarEnd)
        expect(tagAt).toBeGreaterThan(tabBarEnd)
        expect(tagAt).toBeLessThan(firstPanelAt)
    })

    it('T-3106 no dropdown writes the selection and no panel or group header holds a control', () => {
        const dropdowns = [...template.matchAll(/<n-dropdown\b[^>]*>/g)].map((m) => m[0])
        expect(dropdowns.length).toBeGreaterThan(0)
        for (const dropdown of dropdowns) expect(dropdown).not.toMatch(ASSIGNS_SELECTION)
        expect(template).not.toContain('Select Namespace')
        expect(template).not.toContain('namespacesForDropdown')

        for (const { tab, title } of FILTERED_PANELS) {
            const text = panel(tab)
            expect(text, tab).toContain(title)
            expect(count(text, FILTER_TAG), tab).toBe(0)
            expect(text, tab).not.toMatch(/<n-dropdown\b/)
        }

        const headers = [...template.matchAll(/class="listHeaderText"/g)].map((m) => divAt(m.index!))
        expect(headers.length).toBeGreaterThanOrEqual(5)
        expect(headers.some((h) => h.includes('Individual Target Releases:'))).toBe(true)
        for (const header of headers) {
            expect(header).not.toBe('')
            expect(header).not.toMatch(ASSIGNS_SELECTION)
        }
    })

    it('T-3106 the visibility is the pure rule over the instance type and the active tab', () => {
        const shown = computedStatement('namespaceFilterShown')
        expect(shown).toMatch(/computed\(/)
        expect(shown).toContain('namespaceFilterVisible(')
        expect(shown).toContain('instanceType')
        expect(shown).toContain('activeTab.value')
        const options = computedStatement('namespaceFilterOptions')
        expect(options).toContain('namespaceOptions(updatedInstance.value)')
        for (const gone of ['showNamespaceFilter', 'namespacesForDropdown']) {
            expect(script).not.toContain(gone)
            expect(template).not.toContain(gone)
        }
    })
})

describe('InstanceView: what reads the selection (TPF-326)', () => {
    it('T-3107 only the filtered lists and fetchInstance read the selection in the script', () => {
        const declaration = "const selectedNamespace = ref('')"
        expect(script).toContain(declaration)
        let rest = script.replace(declaration, '')
        for (const { name, text } of filteredLists()) {
            expect(text, name).not.toBe('')
            expect(text, name).toContain('selectedNamespace')
            rest = rest.replace(text, '')
        }
        const fetch = functionBody('fetchInstance')
        expect(fetch).toContain("store.dispatch('fetchInstance'")
        rest = rest.replace(fetch, '')
        expect(rest).not.toContain('selectedNamespace')
    })

    it('T-3107 the row builder, the match tooltip, the known namespaces and Product Releases read no selection', () => {
        const cuts: { name: string, text: string, token: string }[] = [
            { name: 'parseDeployedReleases', text: functionBody('parseDeployedReleases'), token: 'originalReleaseId' },
            { name: 'buildMatchTooltipBody', text: functionBody('buildMatchTooltipBody'), token: 'notMatchingSince' },
            { name: 'knownNamespaces', text: computedStatement('knownNamespaces'), token: 'productPlans' },
            {
                name: 'matchedProductFields',
                text: script.slice(script.indexOf('const matchedProductFields'), script.indexOf('const targetReleaseFeilds')),
                token: "key: 'product'"
            }
        ]
        for (const { name, text, token } of cuts) {
            expect(text, name).not.toBe('')
            expect(text, name).toContain(token)
            expect(text, name).not.toContain('selectedNamespace')
            expect(text, name).not.toContain('filterByNamespace')
        }
    })

    it('T-3107 the Instance tab lists Product Releases and Properties unfiltered', () => {
        const instanceTab = panel('instance')
        expect(instanceTab).toContain(':data="updatedInstance.productPlans"')
        expect(instanceTab).toContain(':columns="matchedProductFields"')
        expect(instanceTab).toContain(':data="updatedInstance.properties"')
        for (const name of ['selectedNamespace', 'targetIndividualReleases', 'deployedReleases', 'deployedTab',
            'filteredUnmatchedReleases', 'filteredDeploymentFailures', 'instance-namespace-filter']) {
            expect(instanceTab).not.toContain(name)
        }
    })
})

describe('InstanceView: one filter function and one state (TPF-326)', () => {
    it('T-3108 every filtered list goes through the one function with the one selection', () => {
        const lists = filteredLists()
        expect(lists.length).toBeGreaterThanOrEqual(REQUIRED_LISTS.length)
        for (const { name, text } of lists) {
            expect(text, name).toMatch(/\b(filterByNamespace|deployedTabView)\([^;]*selectedNamespace\.value/)
        }
        expect(script).not.toMatch(/[!=]==\s*['"]ALL['"]/)
        expect(script).not.toMatch(/['"]ALL['"]\s*[!=]==/)
        expect(template).not.toMatch(/'ALL'|"ALL"/)
        expect(count(script, /const selectedNamespace = ref\(/g)).toBe(1)
    })

    it('T-3108 a tab change keeps the selection and nothing puts it in the URL', () => {
        const switchTab = functionBody('switchTab')
        expect(switchTab).toContain('instTab: t')
        expect(switchTab).not.toContain('selectedNamespace')
        const watcher = tabWatcher()
        expect(watcher).toContain('lazyLoadTab(next)')
        expect(watcher).not.toContain('selectedNamespace')
        const navigations = [...script.matchAll(/router\.(push|replace)\(/g)]
            .map((m) => balanced(script, m.index! + m[0].length - 1, '(', ')'))
        expect(navigations.length).toBeGreaterThan(0)
        for (const navigation of navigations) {
            expect(navigation).not.toBe('')
            expect(navigation).not.toMatch(/selectedNamespace|[Nn]amespace\s*:/)
        }
    })

    it('T-3108 the selection is reset where the instance is replaced, after the uuid comparison', () => {
        const fetch = functionBody('fetchInstance')
        const assignAt = fetch.indexOf('updatedInstance.value = updatedInstancePrep')
        const keepAt = fetch.indexOf('selectedNamespace.value = keptNamespace(selectedNamespace.value,')
        const compareAt = fetch.search(/updatedInstance\.value\??\.uuid\s*===\s*updatedInstancePrep\.uuid|updatedInstancePrep\.uuid\s*===\s*updatedInstance\.value\??\.uuid/)
        expect(assignAt).toBeGreaterThan(0)
        expect(compareAt).toBeGreaterThan(0)
        expect(keepAt).toBeGreaterThan(assignAt)
        expect(compareAt).toBeLessThan(assignAt)
        expect(count(script, /updatedInstance\.value = /g)).toBe(1)
        expect(fetch).toMatch(/keptNamespace\(selectedNamespace\.value, namespaceFilterOptions\.value, sameInstance\)/)
    })

    it('T-3108 the counts: the pill total stays unfiltered and each title counts shown of total', () => {
        const pillCount = computedStatement('deploymentFailureCount')
        expect(pillCount).toContain('deploymentFailures')
        expect(pillCount).not.toContain('filterByNamespace')
        expect(pillCount).not.toContain('selectedNamespace')

        const titles = [
            { testId: 'instance-count-target', tab: 'target-releases', args: 'targetIndividualReleases.length, allTargetRows.length, selectedNamespace' },
            { testId: 'instance-count-component', tab: 'deployed-releases', args: 'deployedTab.componentReleases.rows.length, deployedTab.componentReleases.total, selectedNamespace' },
            { testId: 'instance-count-outside', tab: 'deployed-releases', args: 'deployedTab.outsideRequestedProducts.rows.length, deployedTab.outsideRequestedProducts.total, selectedNamespace' },
            { testId: 'instance-count-unmatched', tab: 'deployed-releases', args: 'deployedTab.unmatchedImages.rows.length, deployedTab.unmatchedImages.total, selectedNamespace' },
            { testId: 'instance-count-failures', tab: 'cd-failures', args: 'filteredDeploymentFailures.length, deploymentFailureCount, selectedNamespace' }
        ]
        for (const { testId, tab, args } of titles) {
            const span = spanWithTestId(testId)
            expect(span, testId).toContain('countText(')
            expect(span, testId).toContain(`countText(${args})`)
            expect(count(template, new RegExp(`data-testid="${testId}"`, 'g')), testId).toBe(1)
            expect(panel(tab), testId).toContain(span)
        }
        for (const total of ['allTargetRows', 'allDeployedRows', 'allUnmatchedRows']) {
            const text = computedStatement(total)
            expect(text, total).not.toBe('')
            expect(text, total).not.toContain('filterByNamespace')
        }
    })
})
