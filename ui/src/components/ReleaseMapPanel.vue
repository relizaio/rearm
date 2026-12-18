<template>
    <div class="release-map" data-testid="release-map-panel">
        <div class="map-toolbar">
            <div class="map-legend" data-testid="release-map-legend">
                <span v-for="l in legend" :key="l.key" class="lg">
                    <i :class="['sw', `sw--${l.shape}`]" :style="l.shape === 'dot' ? { background: l.color } : { borderColor: l.color }" />{{ l.label }}
                </span>
            </div>
            <div class="map-actions">
                <span v-if="map && map.downstream.length" class="map-switch" data-testid="release-map-downstream">
                    Downstream:
                    <n-button-group size="small">
                        <n-button v-for="o in DOWNSTREAM_OPTIONS" :key="o.value" :type="downstream === o.value ? 'primary' : 'default'"
                            :data-testid="`release-map-downstream-${o.value.toLowerCase()}`" @click="setDownstream(o.value)">{{ o.label }}</n-button>
                    </n-button-group>
                </span>
                <span class="map-zoom">
                    <n-button size="small" quaternary title="Zoom in" aria-label="Zoom in" data-testid="release-map-zoom-in"
                        :disabled="zoom === null || zoom >= MAP_MAX_ZOOM" @click="zoomBy(MAP_ZOOM_STEP)">
                        <template #icon><n-icon><zoom-in /></n-icon></template>
                    </n-button>
                    <n-button size="small" quaternary title="Zoom out" aria-label="Zoom out" data-testid="release-map-zoom-out"
                        :disabled="zoom === null || zoom <= MAP_MIN_ZOOM" @click="zoomBy(1 / MAP_ZOOM_STEP)">
                        <template #icon><n-icon><zoom-out /></n-icon></template>
                    </n-button>
                </span>
            </div>
        </div>
        <n-alert v-if="notice !== null" :type="view && view.capped ? 'warning' : 'info'" :show-icon="false" class="map-notice" data-testid="release-map-truncated">
            {{ notice }}
        </n-alert>
        <n-alert v-if="loadError !== null" type="error" :show-icon="false" data-testid="release-map-error">
            <span>{{ loadError }}</span>
            <div><n-button size="small" data-testid="release-map-retry" @click="load">Retry</n-button></div>
        </n-alert>
        <div class="map-body">
            <div v-if="loading" class="map-loading" data-testid="release-map-loading"><n-spin size="medium" /></div>
            <div ref="canvas" class="map-canvas" data-testid="release-map-canvas" />
            <div v-if="tip" class="map-tip" :style="{ left: `${tip.x}px`, top: `${tip.y}px` }" data-testid="release-map-tip">{{ tip.text }}</div>
            <div v-if="selected" class="map-details" data-testid="release-map-details">
                <template v-if="selected.kind === 'summary'">
                    <div class="details-title" data-testid="release-map-summary">{{ summaryText(selected.summary) }}</div>
                    <div class="details-line">Switch Downstream to All, above the map, to draw them.</div>
                </template>
                <template v-else-if="selected.kind === 'release'">
                    <div class="details-title">{{ selected.release.group === 'UNAVAILABLE' ? 'Not available' : selected.release.componentName }}</div>
                    <div v-if="selected.release.version" class="details-line" data-testid="release-map-version">Version
                        <router-link v-if="selected.release.uuid !== releaseUuid" :to="{ name: 'ReleaseView', params: { uuid: selected.release.uuid } }"
                            data-testid="release-map-open">{{ selected.release.version }}</router-link>
                        <template v-else>{{ selected.release.version }}</template>
                    </div>
                    <div class="details-line">{{ GROUP_STYLE[selected.release.group].label }}</div>
                    <div v-if="selected.release.artifacts.length" class="details-line">
                        {{ plural(selected.release.artifacts.length, 'artifact') }}
                    </div>
                    <div v-if="selected.release.holders.length" class="details-line">
                        {{ plural(selected.release.holders.reduce((n: number, h: MapHolder) => n + h.artifacts.length, 0), 'artifact') }} on its source code entry and deliverables
                    </div>
                    <div v-if="selected.release.uuid !== releaseUuid && selected.release.group !== 'UNAVAILABLE'" class="details-actions">
                        <n-button size="tiny" :loading="expanding === selected.release.uuid" data-testid="release-map-expand"
                            @click="toggleExpand(selected.release.uuid)">{{ isExpanded(selected.release.uuid) ? 'Collapse release' : 'Expand release' }}</n-button>
                    </div>
                    <div v-if="expandNote !== null" class="details-note" data-testid="release-map-expand-note">{{ expandNote }}</div>
                    <div v-if="expandError !== null" class="details-error" data-testid="release-map-expand-error">{{ expandError }}</div>
                </template>
                <template v-else-if="selected.kind === 'holder'">
                    <div class="details-title">{{ selected.holder.name }}</div>
                    <div class="details-line">{{ HOLDER_STYLE[selected.holder.kind].label }}</div>
                    <div class="details-line">{{ artifactPlace(selected.release, null) }}</div>
                    <div class="details-line">{{ selected.holder.artifacts.length ? plural(selected.holder.artifacts.length, 'artifact') : 'No artifacts' }}</div>
                </template>
                <template v-else>
                    <template v-if="selected.artifact.type === 'BOM'">
                        <div class="details-title">{{ selected.artifact.name }}</div>
                        <a class="details-download" title="The BOM as ReARM augmented it, as CycloneDX 1.6 JSON"
                            data-testid="release-map-download-augmented" @click="download(selected.artifact, false)">Augmented (CycloneDX 1.6)</a>
                        <a class="details-download" title="Download the BOM as uploaded"
                            data-testid="release-map-download-raw" @click="download(selected.artifact, true)">As uploaded</a>
                    </template>
                    <a v-else class="details-title details-download" title="Download the artifact as uploaded"
                        data-testid="release-map-download" @click="download(selected.artifact, true)">{{ selected.artifact.name }}</a>
                    <div class="details-line">{{ selected.artifact.type }}</div>
                    <div class="details-line" data-testid="release-map-artifact-place">{{ artifactPlace(selected.release, selected.holder) }}</div>
                    <div v-if="downloadError !== null" class="details-error" data-testid="release-map-download-error">{{ downloadError }}</div>
                </template>
            </div>
        </div>
    </div>
</template>

<script lang="ts" setup>
// The Map tab of the release page: the release, what it pins, what describes it, what is derived from
// what, the products downstream of it, and the artifacts of each, drawn as one graph. The page is
// reused for another release without a remount, so a change of releaseUuid draws again and an answer
// (of the map or of an expanded release) is applied only when it belongs to the latest load started.
// Cytoscape and its ELK layout are loaded only when the map draws.
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { NAlert, NButton, NButtonGroup, NIcon, NSpin } from 'naive-ui'
import { ZoomIn, ZoomOut } from '@vicons/tabler'
import graphqlClient from '@/utils/graphql'
import graphqlQueries from '@/utils/graphqlQueries'
import { artifactDownloadUrl, artifactFileName, artifactMediaType, downloadArtifactFile, downloadFileName, saveBlob } from '@/utils/artifactDownload'
import {
    CARD_ICON_SPACE, CARD_RIGHT_PADDING, DEFAULT_DOWNSTREAM, DOWNSTREAM_OPTIONS, GROUP_STYLE, HOLDER_STYLE, MAP_MAX_RELEASES,
    artifactPlace, capNotice, emptyExpansionText, expandRelease, legendOf, loadReleaseMap, mapElements, mapLayoutOptions, mapNodeVariables, mapView, summaryText,
    type DownstreamMode, type MapArtifact, type MapExpansion, type MapHolder, type MapRelease, type MapSummary, type MapView, type ReleaseMap
} from '@/utils/releaseMap'
import { loadMapLib } from '@/utils/releaseMapLib'

const props = defineProps<{ releaseUuid: string }>()

const canvas = ref<HTMLElement | null>(null)
const map = shallowRef<ReleaseMap | null>(null)
const loading = ref(false)
const loadError = ref<string | null>(null)
type Selection = { kind: 'release', release: MapRelease }
    | { kind: 'holder', release: MapRelease, holder: MapHolder }
    | { kind: 'artifact', release: MapRelease, artifact: MapArtifact, holder: MapHolder | null }
    | { kind: 'summary', summary: MapSummary }
const selected = shallowRef<Selection | null>(null)
const downstream = ref<DownstreamMode>(DEFAULT_DOWNSTREAM)
// The releases expanded on the map, by uuid: their artifacts and what they brought onto the map.
const expansions = shallowRef<Map<string, MapExpansion>>(new Map())
const expanding = ref<string | null>(null)
const expandError = ref<string | null>(null)
// What the card of a release says when expanding it drew nothing new.
const expandNote = ref<string | null>(null)
// The full name of a node whose label is shortened, shown while the pointer is on it.
const tip = ref<{ text: string, x: number, y: number } | null>(null)
const view = computed<MapView | null>(() => map.value
    ? mapView(map.value, { downstream: downstream.value, expansions: expansions.value })
    : null)
const legend = computed(() => view.value ? legendOf(view.value) : [])
const notice = computed(() => view.value ? capNotice(view.value) : null)
const downloadError = ref<string | null>(null)
let cy: any = null
let run = 0
// The zoom of the drawn map, for the zoom buttons; null while nothing is drawn.
const zoom = ref<number | null>(null)
const MAP_MIN_ZOOM = 0.08
const MAP_MAX_ZOOM = 3
const MAP_ZOOM_STEP = 1.25

// Zoom in or out by a step about the centre of the canvas, within the zoom limits.
function zoomBy (factor: number) {
    if (!cy) return
    const level = Math.min(MAP_MAX_ZOOM, Math.max(MAP_MIN_ZOOM, cy.zoom() * factor))
    cy.zoom({ level, renderedPosition: { x: cy.width() / 2, y: cy.height() / 2 } })
}

function plural (n: number, word: string): string {
    return `${n} ${word}${n === 1 ? '' : 's'}`
}

function isExpanded (uuid: string): boolean {
    return !!view.value?.expanded.includes(uuid)
}

const STYLE = [
    {
        selector: 'node',
        style: {
            'background-color': 'data(color)', 'background-image': 'data(icon)', 'background-fit': 'contain',
            'background-clip': 'none', 'background-width': '58%', 'background-height': '58%',
            label: 'data(label)', 'text-valign': 'bottom', 'text-margin-y': 5, 'text-wrap': 'wrap',
            'text-max-width': '150px', 'font-size': 10, color: '#374151',
            'text-background-color': '#ffffff', 'text-background-opacity': 0.8, 'text-background-padding': '1px'
        }
    },
    // A release is a card, as a task on the boards' PERT tab: white, its group colour as the border, its glyph on the left.
    {
        selector: 'node[kind = "release"]',
        style: {
            shape: 'round-rectangle', width: 'data(width)', 'background-color': '#ffffff', 'border-width': 1.5, 'border-color': 'data(color)',
            // The glyph at its own size (not fit to the card), 12px in from the left.
            height: 'data(height)', 'background-fit': 'none', 'background-width': '20px', 'background-height': '20px',
            'background-position-x': '12px', 'background-position-y': '50%',
            // The label is centred in the part of the card right of the glyph, and wraps there.
            'text-valign': 'center', 'text-halign': 'center', 'text-margin-x': (CARD_ICON_SPACE - CARD_RIGHT_PADDING) / 2, 'text-margin-y': 0,
            'text-max-width': 'data(textWidth)', 'text-overflow-wrap': 'anywhere',
            'text-background-opacity': 0, 'font-size': 11, 'font-weight': 600, color: '#333333'
        }
    },
    { selector: 'node[kind = "release"][group = "UNAVAILABLE"]', style: { 'border-style': 'dashed', 'background-color': '#f7f7f7' } },
    { selector: 'node[?root]', style: { 'background-color': '#e8f0fb', 'border-width': 3, 'font-size': 12 } },
    { selector: 'node[kind = "artifact"]', style: { width: 24, height: 24, 'font-size': 8, color: '#6b7280' } },
    // A source code entry or a deliverable: a box holding its artifacts, its name above it.
    {
        selector: 'node[kind = "holder"]',
        style: {
            shape: 'round-rectangle', 'background-color': '#fafafa', 'background-image': 'none', 'border-width': 1.5,
            'border-color': 'data(color)', padding: '12px', 'text-valign': 'top', 'text-halign': 'center', 'text-margin-y': -4,
            'font-size': 10, 'font-weight': 600, color: '#333333', 'text-max-width': '260px', 'text-events': 'yes',
            // A solid background, so no link line runs through the name.
            'text-background-color': '#ffffff', 'text-background-opacity': 1, 'text-background-padding': '2px'
        }
    },
    // The hint inside a box with no artifacts.
    {
        selector: 'node[kind = "empty"]',
        style: {
            shape: 'round-rectangle', width: 70, height: 18, 'background-opacity': 0, 'background-image': 'none', 'border-width': 0,
            'text-valign': 'center', 'text-margin-y': 0, 'font-size': 9, 'font-style': 'italic', color: '#9ca3af', 'text-background-opacity': 0, events: 'no'
        }
    },
    // Older downstream releases not drawn: a small grey pill, dashed as the PERT tab's blocked tasks; tap to say what it stands for.
    {
        selector: 'node[kind = "summary"]',
        style: {
            shape: 'round-rectangle', width: 84, height: 24, 'background-color': '#f2f2f2', 'background-image': 'none',
            'border-width': 1, 'border-style': 'dashed', 'border-color': 'data(color)', 'text-valign': 'center', 'text-margin-y': 0,
            'font-size': 10, color: '#555555', 'text-background-opacity': 0
        }
    },
    { selector: 'node:selected', style: { 'border-width': 4, 'border-color': '#f59e0b' } },
    {
        selector: 'edge',
        style: {
            width: 2, 'line-color': 'data(color)', 'target-arrow-color': 'data(color)', 'target-arrow-shape': 'triangle',
            'curve-style': 'bezier', 'arrow-scale': 0.9, label: 'data(label)', 'font-size': 8, color: '#6b7280',
            // Under every node, so a link never runs over a card, a box or the name of a box.
            'z-compound-depth': 'bottom',
            'text-rotation': 'autorotate', 'text-background-color': '#ffffff', 'text-background-opacity': 0.8
        }
    },
    { selector: 'edge[kind = "DESCRIBES"]', style: { width: 3 } },
    { selector: 'edge[kind = "DERIVED_FROM"]', style: { width: 2.5, 'line-style': 'dashed', 'line-dash-pattern': [7, 4] } },
    { selector: 'edge[kind = "HAS"]', style: { width: 1, 'line-color': '#d1d5db', 'target-arrow-shape': 'none', label: '' } },
    { selector: 'edge[kind = "MORE"]', style: { width: 1, 'line-color': '#b0b0b0', 'line-style': 'dotted', 'target-arrow-shape': 'none', label: '' } },
    // Rounded right-angle links, labels kept level.
    { selector: 'edge.taxi', style: { 'curve-style': 'round-taxi', 'taxi-direction': 'horizontal', 'taxi-radius': 8, 'text-rotation': 'none' } }
]

function messageOf (e: any): string {
    const gql = e?.graphQLErrors?.[0]?.message ?? e?.errors?.[0]?.message
    return gql || e?.message || 'The map could not be loaded.'
}

function destroy () {
    if (cy) cy.destroy()
    cy = null
    selected.value = null
    tip.value = null
    zoom.value = null
}

// The selection again after a redraw, from the releases now drawn.
function reselect (v: MapView, prev: Selection | null): Selection | null {
    if (!prev) return null
    if (prev.kind === 'summary') {
        const summary = v.summaries.find((sm) => sm.key === prev.summary.key)
        return summary ? { kind: 'summary', summary } : null
    }
    const release = v.releases.find((r) => r.uuid === prev.release.uuid)
    if (!release) return null
    if (prev.kind === 'release') return { kind: 'release', release }
    const holder = prev.kind === 'holder' || prev.holder
        ? release.holders.find((h) => h.uuid === (prev.kind === 'holder' ? prev.holder.uuid : prev.holder!.uuid)) ?? null
        : null
    if (prev.kind === 'holder') return holder ? { kind: 'holder', release, holder } : null
    const artifact = (holder ? holder.artifacts : release.artifacts).find((a) => a.uuid === prev.artifact.uuid)
    return artifact ? { kind: 'artifact', release, artifact, holder } : null
}

async function draw (myRun: number) {
    const v = view.value
    if (!v) return
    const cytoscape = await loadMapLib()
    await nextTick()
    if (myRun !== run || !canvas.value) return
    const prev = selected.value
    destroy()
    const byUuid = new Map(v.releases.map((r) => [r.uuid, r]))
    const own = cytoscape({
        container: canvas.value,
        elements: mapElements(v),
        style: STYLE as any,
        layout: { name: 'preset' },
        wheelSensitivity: 0.3,
        // Low enough that a full map of tall columns still fits.
        minZoom: MAP_MIN_ZOOM,
        maxZoom: MAP_MAX_ZOOM
    })
    cy = own
    // The layout runs after the graph is built and the map fits itself to it once it stops.
    const layout = own.layout(mapLayoutOptions())
    layout.one('layoutstop', () => { if (cy === own) own.fit(undefined, 30) })
    layout.run()
    cy.on('tap', 'node', (evt: any) => {
        const d = evt.target.data()
        if (d.kind === 'summary') {
            const summary = v.summaries.find((sm) => sm.key === d.summary)
            selected.value = summary ? { kind: 'summary', summary } : null
            return
        }
        const release = byUuid.get(d.kind === 'release' ? d.id : d.release)
        if (!release) return
        const holder = d.holder ? release.holders.find((h) => h.uuid === d.holder && h.kind === d.holderKind) ?? null : null
        if (d.kind === 'release') {
            selected.value = { kind: 'release', release }
        } else if (d.kind === 'holder') {
            selected.value = holder ? { kind: 'holder', release, holder } : null
        } else {
            const artifact = (holder ? holder.artifacts : release.artifacts).find((a) => a.uuid === d.artifact)
            selected.value = artifact ? { kind: 'artifact', release, artifact, holder } : null
        }
    })
    cy.on('tap', (evt: any) => { if (evt.target === cy) selected.value = null })
    cy.on('mouseover', 'node', (evt: any) => {
        const text = evt.target.data('title')
        const at = evt.renderedPosition
        tip.value = text && at ? { text, x: at.x + 14, y: at.y + 14 } : null
    })
    cy.on('mouseout', 'node', () => { tip.value = null })
    cy.on('viewport', () => { tip.value = null })
    cy.on('zoom', () => { if (cy === own) zoom.value = own.zoom() })
    zoom.value = own.zoom()
    selected.value = reselect(v, prev)
}

async function fetchNode (releaseUuid: string, isRoot: boolean, artifacts = false) {
    const res: any = await graphqlClient.query({
        query: graphqlQueries.ReleaseMapNodeGql,
        variables: mapNodeVariables(releaseUuid, isRoot, artifacts),
        fetchPolicy: 'no-cache'
    })
    return res.data
}

async function load () {
    const myRun = ++run
    const root = props.releaseUuid
    destroy()
    map.value = null
    expansions.value = new Map()
    expanding.value = null
    expandError.value = null
    expandNote.value = null
    loadError.value = null
    loading.value = true
    try {
        const m = await loadReleaseMap(root, (releaseUuid, isRoot) => fetchNode(releaseUuid, isRoot))
        if (myRun !== run) return
        map.value = m
        loading.value = false
        await draw(myRun)
    } catch (e: any) {
        if (myRun !== run) return
        loadError.value = messageOf(e)
        loading.value = false
    }
}

// Expand release: fetch it with its source code entry and deliverables, and the releases it pins or
// that describe it which are not on the map yet, within MAP_MAX_RELEASES, and draw them. Collapse
// release drops what it brought, unless something else still brings it, and the expansions of the
// releases that leave the map. An answer that comes after the map moved on is dropped.
async function toggleExpand (uuid: string) {
    expandError.value = null
    expandNote.value = null
    if (expansions.value.has(uuid)) {
        const next = new Map(expansions.value)
        next.delete(uuid)
        const kept = mapView(map.value!, { downstream: downstream.value, expansions: next }).expanded
        expansions.value = new Map([...next].filter(([k]) => kept.includes(k)))
        await draw(run)
        return
    }
    const myRun = run
    expanding.value = uuid
    try {
        const v = view.value!
        const x = await expandRelease(uuid, fetchNode, new Map(v.releases.map((r) => [r.uuid, r])), MAP_MAX_RELEASES - v.releases.length)
        if (myRun !== run) return
        expanding.value = null
        const release = v.releases.find((r) => r.uuid === uuid)
        const next = new Map(expansions.value).set(uuid, x)
        // Nothing new to draw: say why on the card, and leave the release as it was, to expand again later.
        const empty = release ? emptyExpansionText(x, release, v, mapView(map.value!, { downstream: downstream.value, expansions: next })) : null
        if (empty !== null) {
            expandNote.value = empty
            return
        }
        expansions.value = next
        await draw(myRun)
    } catch (e: any) {
        if (myRun !== run) return
        expanding.value = null
        expandError.value = `The release could not be expanded: ${messageOf(e)}`
    }
}

// Downstream: the latest release of each product, or all of them.
async function setDownstream (value: DownstreamMode) {
    if (downstream.value === value) return
    downstream.value = value
    await draw(run)
}

// A BOM downloads augmented (CycloneDX 1.6, the /download endpoint) or as uploaded, named as on the
// release page; any other artifact as uploaded, named after its display identifier.
async function download (a: MapArtifact, raw: boolean) {
    downloadError.value = null
    try {
        const file = await downloadArtifactFile(artifactDownloadUrl(a.uuid, raw))
        const name = a.type === 'BOM'
            ? artifactFileName(a, raw)
            : downloadFileName(a.name, `${a.uuid}-${a.type || 'artifact'}`)
        saveBlob(file.bytes, name, file.mediaType ?? artifactMediaType(a))
    } catch (e: any) {
        downloadError.value = `Download failed: ${e?.message || 'unknown error'}`
    }
}

const selectedRelease = (sel: Selection | null) => sel && sel.kind !== 'summary' ? sel.release.uuid : null
watch(selected, (now, before) => {
    downloadError.value = null
    if (selectedRelease(now) !== selectedRelease(before)) {
        expandError.value = null
        expandNote.value = null
    }
})

watch(() => props.releaseUuid, load)
onMounted(load)
onBeforeUnmount(() => {
    run++
    destroy()
})
</script>

<style scoped lang="scss">
.map-toolbar {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
    align-items: flex-start;
    gap: 8px 12px;
    margin-bottom: 8px;
}
.map-legend {
    flex: 1 1 320px;
    display: flex;
    flex-wrap: wrap;
    gap: 6px 14px;
    font-size: 11px;
    color: #6b7280;
    .lg { display: inline-flex; align-items: center; gap: 5px; }
    .sw {
        display: inline-block;
        &--dot { width: 10px; height: 10px; border-radius: 50%; }
        &--line { width: 16px; height: 0; border-top: 2px solid; }
        &--dashed { width: 16px; height: 0; border-top: 2px dashed; }
        &--box { width: 14px; height: 10px; border: 1.5px solid; border-radius: 3px; background: #fafafa; }
        &--pill { width: 16px; height: 8px; border: 1px dashed; border-radius: 4px; background: #f2f2f2; }
    }
}
.map-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; align-items: center; gap: 6px 10px; margin-left: auto; }
.map-switch { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: #4b5563; white-space: nowrap; }
.map-zoom { display: inline-flex; align-items: center; gap: 2px; margin-right: 12px; }
.map-notice { margin-bottom: 8px; }
.map-tip {
    position: absolute;
    z-index: 4;
    max-width: 420px;
    padding: 3px 7px;
    background: #111827;
    color: #ffffff;
    border-radius: 4px;
    font-size: 11px;
    word-break: break-all;
    pointer-events: none;
}
.map-body {
    position: relative;
    border: 1px solid #e5e7eb;
    border-radius: 6px;
    background-color: #ffffff;
    background-image: radial-gradient(#e5e7eb 1px, transparent 1px);
    background-size: 18px 18px;
}
.map-canvas { width: 100%; height: 640px; }
.map-loading {
    position: absolute;
    inset: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    z-index: 2;
}
.map-details {
    position: absolute;
    top: 10px;
    right: 10px;
    max-width: 280px;
    padding: 10px 12px;
    background: #ffffff;
    border: 1px solid #e5e7eb;
    border-radius: 6px;
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.08);
    font-size: 12px;
    z-index: 3;
    .details-title { font-weight: 600; margin-bottom: 4px; word-break: break-word; }
    .details-line { color: #4b5563; margin-bottom: 2px; word-break: break-word; }
    .details-download { display: block; color: #2563eb; cursor: pointer; text-decoration: underline; margin-bottom: 2px; }
    .details-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; margin-top: 6px; }
    .details-error { color: #b91c1c; margin-top: 6px; word-break: break-word; }
    .details-note { color: #6b7280; margin-top: 6px; word-break: break-word; }
}
</style>
