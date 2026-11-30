// The Component cell of the Safety Context tables (release levels, release proposals and the organization
// inbox): name and version on one line over the full purl, so nothing is cut. Every value is a text child.
import { h } from 'vue'
import { purlNameVersion } from '@/utils/safetyContextView'

export function renderComponentCell (purl: string | null | undefined) {
    if (!purl) return h('div', { 'data-testid': 'safety-component' }, [componentNameLine('-')])
    const { name, version } = purlNameVersion(purl)
    if (!name) return h('div', { 'data-testid': 'safety-component' }, [componentNameLine(purl)])
    return h('div', { 'data-testid': 'safety-component' }, [
        componentNameLine(version ? `${name} ${version}` : name),
        h('div', { 'data-testid': 'safety-component-purl', class: 'text-muted', style: 'font-size: 12px; overflow-wrap: anywhere;' },
            purl)
    ])
}

function componentNameLine (text: string) {
    return h('div', { 'data-testid': 'safety-component-name', style: 'font-weight: 500; overflow-wrap: anywhere;' }, text)
}
