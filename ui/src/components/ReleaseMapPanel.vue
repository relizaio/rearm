<template>
    <div class="release-map" data-testid="release-map-panel">
        <div class="map-toolbar">
            <div class="map-legend" data-testid="release-map-legend">
                <span v-for="l in legend" :key="l.key" class="lg">
                    <i :class="['sw', `sw--${l.shape}`]" :style="l.shape === 'dot' ? { background: l.color } : { borderColor: l.color }" />{{ l.label }}
                </span>
            </div>
            <div class="map-actions">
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
                        {{ selected.release.artifacts.length }} artifact{{ selected.release.artifacts.length === 1 ? '' : 's' }}
                    </div>
                    <router-link v-if="selected.release.uuid !== releaseUuid && selected.release.group !== 'UNAVAILABLE'"
                        :to="{ name: 'ReleaseView', params: { uuid: selected.release.uuid } }" data-testid="release-map-open">Open release</router-link>
                </template>
                <template v-else>
                    <a class="details-title details-download" title="Download the artifact as uploaded"
                        data-testid="release-map-download" @click="download(selected.artifact)">{{ selected.artifact.name }}</a>
                    <div class="details-line">{{ selected.artifact.type }}</div>
                    <div class="details-line">On {{ selected.release.componentName }} {{ selected.release.version }}</div>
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
// the latest load started.
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { NAlert, NButton, NSpin } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import graphqlQueries from '@/utils/graphqlQueries'
import { artifactDownloadUrl, downloadArtifactFile, downloadFileName, saveBlob } from '@/utils/artifactDownload'
import {
    GROUP_STYLE, MAP_MAX_DEPTH, MAP_MAX_RELEASES, legendOf, loadReleaseMap, mapElements,
    type MapArtifact, type MapRelease, type ReleaseMap
} from '@/utils/releaseMap'

const props = defineProps<{ releaseUuid: string }>()

const canvas = ref<HTMLElement | null>(null)
const map = shallowRef<ReleaseMap | null>(null)
const loading = ref(false)
const loadError = ref<string | null>(null)
const drawn = ref(false)
const selected = shallowRef<{ kind: 'release', release: MapRelease } | { kind: 'artifact', release: MapRelease, artifact: MapArtifact } | null>(null)
const legend = computed(() => map.value ? legendOf(map.value) : [])
const downloadError = ref<string | null>(null)
let cy: any = null
let run = 0

const LAYOUT = {
    name: 'cose',
    animate: false,
    randomize: true,
    padding: 30,
    componentSpacing: 80,
    nodeOverlap: 20,
    nodeRepulsion: (n: any) => n.data('kind') === 'artifact' ? 8000 : 40000,
    idealEdgeLength: (e: any) => e.data('kind') === 'HAS' ? 50 : 160,
    edgeElasticity: (e: any) => e.data('kind') === 'HAS' ? 200 : 60,
    gravity: 0.25,
    numIter: 3000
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
    { selector: 'node[kind = "release"]', style: { width: 44, height: 44, 'font-size': 11, 'font-weight': 600 } },
    { selector: 'node[?root]', style: { width: 64, height: 64, 'border-width': 5, 'border-color': '#bfdbfe', 'font-size': 12 } },
    { selector: 'node[kind = "artifact"]', style: { width: 24, height: 24, 'font-size': 8, color: '#6b7280' } },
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
    { selector: 'edge[kind = "HAS"]', style: { width: 1, 'line-color': '#d1d5db', 'target-arrow-shape': 'none', label: '' } }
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
    const { default: cytoscape } = await import('cytoscape')
    await nextTick()
    if (myRun !== run || !canvas.value) return
    destroy()
    const byUuid = new Map(m.releases.map((r) => [r.uuid, r]))
    cy = cytoscape({
        container: canvas.value,
        elements: mapElements(m),
        style: STYLE as any,
        layout: LAYOUT as any,
        wheelSensitivity: 0.3,
        minZoom: 0.2,
        maxZoom: 3
    })
    cy.on('tap', 'node', (evt: any) => {
        const d = evt.target.data()
        const release = byUuid.get(d.kind === 'release' ? d.id : d.release)
        if (!release) return
        if (d.kind === 'release') {
            selected.value = { kind: 'release', release }
        } else {
            const artifact = release.artifacts.find((a) => a.uuid === d.artifact)
            selected.value = artifact ? { kind: 'artifact', release, artifact } : null
        }
    })
    cy.on('tap', (evt: any) => { if (evt.target === cy) selected.value = null })
    drawn.value = true
}

async function load () {
    const myRun = ++run
    const root = props.releaseUuid
    destroy()
    map.value = null
    loadError.value = null
    loading.value = true
    try {
        const m = await loadReleaseMap(root, async (releaseUuid, isRoot) => {
            const res: any = await graphqlClient.query({
                query: graphqlQueries.ReleaseMapNodeGql,
                variables: { releaseUuid, root: isRoot },
                fetchPolicy: 'no-cache'
            })
            return res.data
        })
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
    if (cy) cy.layout(LAYOUT).run()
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
    }
}
.map-actions { display: flex; gap: 6px; flex-shrink: 0; }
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
