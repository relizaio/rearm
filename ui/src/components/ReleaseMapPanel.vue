<template>
    <div class="release-map" data-testid="release-map-panel">
        <div class="map-toolbar">
            <div class="map-legend" data-testid="release-map-legend">
                <span v-for="l in legend" :key="l.key" class="lg">
                    <i :class="['sw', `sw--${l.shape}`]" :style="l.shape === 'dot' ? { background: l.color } : { borderColor: l.color }" />{{ l.label }}
                </span>
            </div>
            <div class="map-actions">
                <label class="map-toggle" title="Also show the source code entry and deliverable artifacts of every release, not only of this one">
                    <n-switch size="small" :value="allArtifacts" data-testid="release-map-all-artifacts" @update:value="setAllArtifacts" />
                    Show all artifacts
                </label>
                <n-button-group size="small">
                    <n-button v-for="o in MAP_LAYOUT_OPTIONS" :key="o.value" :type="layout === o.value ? 'primary' : 'default'"
                        :data-testid="`release-map-layout-${o.value.toLowerCase()}`" @click="setLayout(o.value)">{{ o.label }}</n-button>
                </n-button-group>
                <n-button size="small" data-testid="release-map-arrange" :disabled="!drawn" @click="arrange">Re-arrange</n-button>
                <n-button size="small" data-testid="release-map-fit" :disabled="!drawn" @click="fit">Fit</n-button>
            </div>
        </div>
        <n-alert v-if="map && map.truncated" type="info" :show-icon="false" data-testid="release-map-truncated">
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
                    <div v-if="selectedHolders.length" class="details-line">
                        {{ plural(selectedHolders.reduce((n, h) => n + h.artifacts.length, 0), 'artifact') }} on its source code entry and deliverables
                    </div>
                    <router-link v-if="selected.release.uuid !== releaseUuid && selected.release.group !== 'UNAVAILABLE'"
                        :to="{ name: 'ReleaseView', params: { uuid: selected.release.uuid } }" data-testid="release-map-open">Open release</router-link>
                </template>
                <template v-else-if="selected.kind === 'holder'">
                    <div class="details-title">{{ selected.holder.name }}</div>
                    <div class="details-line">{{ HOLDER_STYLE[selected.holder.kind].label }}</div>
                    <div class="details-line">{{ artifactPlace(selected.release, null) }}</div>
                    <div class="details-line">{{ plural(selected.holder.artifacts.length, 'artifact') }}</div>
                </template>
                <template v-else>
                    <a class="details-title details-download" title="Download the artifact as uploaded"
                        data-testid="release-map-download" @click="download(selected.artifact)">{{ selected.artifact.name }}</a>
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
// what, and the artifacts of each, drawn as one graph. The page is reused for another release without
// a remount, so a change of releaseUuid draws again and an answer is applied only when it belongs to
// the latest load started. Cytoscape and its ELK layout are loaded only when the map draws.
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { NAlert, NButton, NButtonGroup, NSpin, NSwitch } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import graphqlQueries from '@/utils/graphqlQueries'
import { artifactDownloadUrl, downloadArtifactFile, downloadFileName, saveBlob } from '@/utils/artifactDownload'
import {
    DEFAULT_MAP_LAYOUT, GROUP_STYLE, HOLDER_STYLE, MAP_LAYOUT_OPTIONS, MAP_MAX_DEPTH, MAP_MAX_RELEASES, artifactPlace,
    holdersShown, legendOf, loadReleaseMap, mapElements, mapLayoutOptions, mapNodeVariables,
    type MapArtifact, type MapHolder, type MapLayoutKind, type MapRelease, type ReleaseMap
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
const allArtifacts = ref(false)
const layout = ref<MapLayoutKind>(DEFAULT_MAP_LAYOUT)
const legend = computed(() => map.value ? legendOf(map.value, { allArtifacts: allArtifacts.value }) : [])
const selectedHolders = computed(() => selected.value?.kind === 'release' && map.value
    ? holdersShown(map.value, selected.value.release, { allArtifacts: allArtifacts.value }) : [])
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

async function draw (m: ReleaseMap, myRun: number) {
    const cytoscape = await loadMapLib()
    await nextTick()
    if (myRun !== run || !canvas.value) return
    destroy()
    const byUuid = new Map(m.releases.map((r) => [r.uuid, r]))
    cy = cytoscape({
        container: canvas.value,
        elements: mapElements(m, { allArtifacts: allArtifacts.value, layout: layout.value }),
        style: STYLE as any,
        layout: mapLayoutOptions(layout.value),
        wheelSensitivity: 0.3,
        minZoom: 0.2,
        maxZoom: 3
    })
    cy.on('tap', 'node', (evt: any) => {
        const d = evt.target.data()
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
    drawn.value = true
}

async function load () {
    const myRun = ++run
    const root = props.releaseUuid
    const all = allArtifacts.value
    destroy()
    map.value = null
    loadError.value = null
    loading.value = true
    try {
        const m = await loadReleaseMap(root, async (releaseUuid, isRoot) => {
            const res: any = await graphqlClient.query({
                query: graphqlQueries.ReleaseMapNodeGql,
                variables: mapNodeVariables(releaseUuid, isRoot, all),
                fetchPolicy: 'no-cache'
            })
            return res.data
        }, { allArtifacts: all })
        if (myRun !== run) return
        map.value = m
        loading.value = false
        await draw(m, myRun)
    } catch (e: any) {
        if (myRun !== run) return
        loadError.value = messageOf(e)
        loading.value = false
    }
}

// The artifact as it was uploaded (the raw download of its latest version), named after its display identifier.
async function download (a: MapArtifact) {
    downloadError.value = null
    try {
        const file = await downloadArtifactFile(artifactDownloadUrl(a.uuid, true))
        saveBlob(file.bytes, downloadFileName(a.name, `${a.uuid}-${a.type || 'artifact'}`), file.mediaType ?? undefined)
    } catch (e: any) {
        downloadError.value = `Download failed: ${e?.message || 'unknown error'}`
    }
}

watch(selected, () => { downloadError.value = null })

function arrange () {
    if (cy) cy.layout(mapLayoutOptions(layout.value)).run()
}

// Show all artifacts: the extra fields of the other releases are fetched only when it is turned on;
// turning it off draws the map already loaded without them.
async function setAllArtifacts (value: boolean) {
    allArtifacts.value = value
    if (!map.value) {
        if (loading.value && value) await load()
        return
    }
    if (value && !map.value.allArtifacts) {
        await load()
        return
    }
    await draw(map.value, run)
}

// Layered or Free: the map is drawn again, with taxi links for Layered.
async function setLayout (value: MapLayoutKind) {
    if (layout.value === value) return
    layout.value = value
    if (map.value) await draw(map.value, run)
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
    }
}
.map-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; align-items: center; gap: 6px 10px; flex-shrink: 0; }
.map-toggle { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: #4b5563; cursor: pointer; }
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
    .details-download { display: block; color: #2563eb; cursor: pointer; text-decoration: underline; }
    .details-error { color: #b91c1c; margin-top: 6px; word-break: break-word; }
}
</style>
