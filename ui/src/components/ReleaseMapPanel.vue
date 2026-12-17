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
                <n-button-group size="small">
                    <n-button v-for="o in MAP_LAYOUT_OPTIONS" :key="o.value" :type="layout === o.value ? 'primary' : 'default'"
                        :data-testid="`release-map-layout-${o.value.toLowerCase()}`" @click="setLayout(o.value)">{{ o.label }}</n-button>
                </n-button-group>
                <n-button size="small" data-testid="release-map-arrange" :disabled="!drawn" @click="arrange">Re-arrange</n-button>
                <n-button size="small" data-testid="release-map-fit" :disabled="!drawn" @click="fit">Fit</n-button>
            </div>
        </div>
        <n-alert v-if="view && view.truncated" type="info" :show-icon="false" data-testid="release-map-truncated">
            The map stops {{ MAP_MAX_DEPTH }} links away from this release or at {{ MAP_MAX_RELEASES }} releases. Open a release on the map to map from there.
        </n-alert>
        <n-alert v-if="loadError !== null" type="error" :show-icon="false" data-testid="release-map-error">
            <span>{{ loadError }}</span>
            <div><n-button size="small" data-testid="release-map-retry" @click="load">Retry</n-button></div>
        </n-alert>
        <div class="map-body">
            <div v-if="loading" class="map-loading" data-testid="release-map-loading"><n-spin size="medium" /></div>
            <div ref="canvas" class="map-canvas" data-testid="release-map-canvas" />
            <div v-if="selected" class="map-details" data-testid="release-map-details">
                <template v-if="selected.kind === 'release'">
                    <div class="details-title">{{ selected.release.group === 'UNAVAILABLE' ? 'Not available' : selected.release.componentName }}</div>
                    <div v-if="selected.release.version" class="details-line">Version {{ selected.release.version }}</div>
                    <div class="details-line">{{ GROUP_STYLE[selected.release.group].label }}</div>
                    <div v-if="selected.release.artifacts.length" class="details-line">
                        {{ plural(selected.release.artifacts.length, 'artifact') }}
                    </div>
                    <div v-if="selected.release.holders.length" class="details-line">
                        {{ plural(selected.release.holders.reduce((n: number, h: MapHolder) => n + h.artifacts.length, 0), 'artifact') }} on its source code entry and deliverables
                    </div>
                    <div class="details-actions">
                        <router-link v-if="selected.release.uuid !== releaseUuid && selected.release.group !== 'UNAVAILABLE'"
                            :to="{ name: 'ReleaseView', params: { uuid: selected.release.uuid } }" data-testid="release-map-open">Open release</router-link>
                        <n-button v-if="selected.release.uuid !== releaseUuid && selected.release.group !== 'UNAVAILABLE'" size="tiny"
                            :loading="artifactsLoading === selected.release.uuid" data-testid="release-map-artifacts"
                            @click="toggleArtifacts(selected.release.uuid)">{{ extraArtifacts.has(selected.release.uuid) ? 'Hide artifacts' : 'Show artifacts' }}</n-button>
                        <n-button v-if="selectedSummary" size="tiny" data-testid="release-map-expand" @click="expand(selectedSummary.key)">
                            Show all {{ selectedGroupSize }} releases
                        </n-button>
                        <n-button v-else-if="selectedCollapsible" size="tiny" data-testid="release-map-collapse" @click="collapse(selected.release.downstream!)">
                            Show the latest only
                        </n-button>
                    </div>
                    <div v-if="artifactsError !== null" class="details-error" data-testid="release-map-artifacts-error">{{ artifactsError }}</div>
                </template>
                <template v-else-if="selected.kind === 'holder'">
                    <div class="details-title">{{ selected.holder.name }}</div>
                    <div class="details-line">{{ HOLDER_STYLE[selected.holder.kind].label }}</div>
                    <div class="details-line">{{ artifactPlace(selected.release, null) }}</div>
                    <div class="details-line">{{ plural(selected.holder.artifacts.length, 'artifact') }}</div>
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
// (of the map or of a release's artifacts) is applied only when it belongs to the latest load started.
// Cytoscape and its ELK layout are loaded only when the map draws.
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { NAlert, NButton, NButtonGroup, NSpin } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import graphqlQueries from '@/utils/graphqlQueries'
import { artifactDownloadUrl, artifactFileName, artifactMediaType, downloadArtifactFile, downloadFileName, saveBlob } from '@/utils/artifactDownload'
import {
    DEFAULT_DOWNSTREAM, DEFAULT_MAP_LAYOUT, DOWNSTREAM_OPTIONS, GROUP_STYLE, HOLDER_STYLE, MAP_LAYOUT_OPTIONS, MAP_MAX_DEPTH, MAP_MAX_RELEASES,
    artifactPlace, legendOf, loadReleaseMap, mapElements, mapLayoutOptions, mapNodeVariables, mapView, releaseOf,
    type DownstreamMode, type MapArtifact, type MapHolder, type MapLayoutKind, type MapRelease, type MapView, type ReleaseMap
} from '@/utils/releaseMap'
import { loadMapLib } from '@/utils/releaseMapLib'

const props = defineProps<{ releaseUuid: string }>()

const canvas = ref<HTMLElement | null>(null)
const map = shallowRef<ReleaseMap | null>(null)
const loading = ref(false)
const loadError = ref<string | null>(null)
const drawn = ref(false)
type Selection = { kind: 'release', release: MapRelease }
    | { kind: 'holder', release: MapRelease, holder: MapHolder }
    | { kind: 'artifact', release: MapRelease, artifact: MapArtifact, holder: MapHolder | null }
const selected = shallowRef<Selection | null>(null)
const layout = ref<MapLayoutKind>(DEFAULT_MAP_LAYOUT)
const downstream = ref<DownstreamMode>(DEFAULT_DOWNSTREAM)
const expanded = shallowRef<Set<string>>(new Set())
// The artifacts fetched on request, by release uuid; a release in here is drawn with its boxes.
const extraArtifacts = shallowRef<Map<string, { artifacts: MapArtifact[], holders: MapHolder[] }>>(new Map())
const artifactsLoading = ref<string | null>(null)
const artifactsError = ref<string | null>(null)
const view = computed<MapView | null>(() => map.value
    ? mapView(map.value, { downstream: downstream.value, expanded: expanded.value, artifacts: extraArtifacts.value })
    : null)
const legend = computed(() => view.value ? legendOf(view.value) : [])
// For a downstream release whose group has releases not drawn: its summary; and whether its group can be folded back.
const selectedSummary = computed(() => {
    const r = selected.value?.kind === 'release' ? selected.value.release : null
    return r?.downstream ? view.value?.summaries.find((sm) => sm.key === r.downstream) ?? null : null
})
const selectedGroupSize = computed(() => map.value?.downstream.find((g) => g.key === selectedSummary.value?.key)?.releases.length ?? 0)
const selectedCollapsible = computed(() => {
    const r = selected.value?.kind === 'release' ? selected.value.release : null
    return !!r?.downstream && downstream.value === 'LATEST' && expanded.value.has(r.downstream)
})
const downloadError = ref<string | null>(null)
let cy: any = null
let run = 0

function plural (n: number, word: string): string {
    return `${n} ${word}${n === 1 ? '' : 's'}`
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
            shape: 'round-rectangle', width: 'data(width)', height: 50, 'background-color': '#ffffff', 'border-width': 1.5, 'border-color': 'data(color)',
            'background-width': '20px', 'background-height': '20px', 'background-position-x': '10px', 'background-position-y': '50%',
            'text-valign': 'center', 'text-halign': 'center', 'text-margin-x': 14, 'text-margin-y': 0, 'text-max-width': '260px',
            'text-overflow-wrap': 'anywhere',
            'text-background-opacity': 0, 'font-size': 11, 'font-weight': 600, color: '#333333'
        }
    },
    { selector: 'node[kind = "release"][group = "UNAVAILABLE"]', style: { 'border-style': 'dashed', 'background-color': '#f7f7f7' } },
    { selector: 'node[?root]', style: { height: 58, 'background-color': '#e8f0fb', 'border-width': 3, 'font-size': 12 } },
    { selector: 'node[kind = "artifact"]', style: { width: 24, height: 24, 'font-size': 8, color: '#6b7280' } },
    // A source code entry or a deliverable: a box holding its artifacts, its name above it.
    {
        selector: 'node[kind = "holder"]',
        style: {
            shape: 'round-rectangle', 'background-color': '#fafafa', 'background-image': 'none', 'border-width': 1.5,
            'border-color': 'data(color)', padding: '12px', 'text-valign': 'top', 'text-halign': 'center', 'text-margin-y': -4,
            'font-size': 10, 'font-weight': 600, color: '#333333', 'text-background-opacity': 0, 'text-max-width': '200px'
        }
    },
    // Older downstream releases not drawn: a small grey pill, dashed as the PERT tab's blocked tasks; tap to show them.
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
            'text-rotation': 'autorotate', 'text-background-color': '#ffffff', 'text-background-opacity': 0.8
        }
    },
    { selector: 'edge[kind = "DESCRIBES"]', style: { width: 3 } },
    { selector: 'edge[kind = "DERIVED_FROM"]', style: { width: 2.5, 'line-style': 'dashed', 'line-dash-pattern': [7, 4] } },
    { selector: 'edge[kind = "HAS"]', style: { width: 1, 'line-color': '#d1d5db', 'target-arrow-shape': 'none', label: '' } },
    { selector: 'edge[kind = "TIE"]', style: { visibility: 'hidden', events: 'no', label: '' } },
    { selector: 'edge[kind = "MORE"]', style: { width: 1, 'line-color': '#b0b0b0', 'line-style': 'dotted', 'target-arrow-shape': 'none', label: '' } },
    // Layered: rounded right-angle links, labels kept level.
    { selector: 'edge.taxi', style: { 'curve-style': 'round-taxi', 'taxi-direction': 'horizontal', 'taxi-radius': 8, 'text-rotation': 'none' } }
]

function messageOf (e: any): string {
    const gql = e?.graphQLErrors?.[0]?.message ?? e?.errors?.[0]?.message
    return gql || e?.message || 'The map could not be loaded.'
}

function destroy () {
    if (cy) cy.destroy()
    cy = null
    drawn.value = false
    selected.value = null
}

// The selection again after a redraw, from the releases now drawn.
function reselect (v: MapView, prev: Selection | null): Selection | null {
    if (!prev) return null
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
    cy = cytoscape({
        container: canvas.value,
        elements: mapElements(v, { layout: layout.value }),
        style: STYLE as any,
        layout: mapLayoutOptions(layout.value),
        wheelSensitivity: 0.3,
        minZoom: 0.2,
        maxZoom: 3
    })
    cy.on('tap', 'node', (evt: any) => {
        const d = evt.target.data()
        if (d.kind === 'summary') {
            expand(d.summary)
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
    selected.value = reselect(v, prev)
    drawn.value = true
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
    expanded.value = new Set()
    extraArtifacts.value = new Map()
    artifactsLoading.value = null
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

// Show artifacts: fetch only that release, with its source code entry and deliverables, and draw them;
// Hide artifacts drops them again. An answer that comes after the map moved on is dropped.
async function toggleArtifacts (uuid: string) {
    artifactsError.value = null
    if (extraArtifacts.value.has(uuid)) {
        const next = new Map(extraArtifacts.value)
        next.delete(uuid)
        extraArtifacts.value = next
        await draw(run)
        return
    }
    const myRun = run
    artifactsLoading.value = uuid
    try {
        const data = await fetchNode(uuid, false, true)
        if (myRun !== run) return
        if (!data?.release) throw new Error('The release could not be read.')
        const r = releaseOf({ ...data.release, uuid }, 0)
        extraArtifacts.value = new Map(extraArtifacts.value).set(uuid, { artifacts: r.artifacts, holders: r.holders })
        artifactsLoading.value = null
        await draw(myRun)
    } catch (e: any) {
        if (myRun !== run) return
        artifactsLoading.value = null
        artifactsError.value = `Artifacts could not be loaded: ${messageOf(e)}`
    }
}

// Downstream groups: a summary node (or its release's card) opens one group; the toolbar switch opens all.
async function expand (key: string) {
    if (expanded.value.has(key)) return
    expanded.value = new Set([...expanded.value, key])
    await draw(run)
}
async function collapse (key: string) {
    const next = new Set(expanded.value)
    next.delete(key)
    expanded.value = next
    await draw(run)
}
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

watch(selected, (now, before) => {
    downloadError.value = null
    if (now?.release.uuid !== before?.release.uuid) artifactsError.value = null
})

function arrange () {
    if (cy) cy.layout(mapLayoutOptions(layout.value)).run()
}

// Layered or Free: the map is drawn again, with taxi links for Layered.
async function setLayout (value: MapLayoutKind) {
    if (layout.value === value) return
    layout.value = value
    await draw(run)
}
function fit () {
    if (cy) cy.fit(undefined, 30)
}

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
    justify-content: space-between;
    align-items: flex-start;
    gap: 12px;
    margin-bottom: 8px;
}
.map-legend {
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
.map-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; align-items: center; gap: 6px 10px; flex-shrink: 0; }
.map-switch { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: #4b5563; }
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
}
</style>
