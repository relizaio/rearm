// Cytoscape with the ELK layout registered, for the Map tab of the release page. Both are imported
// dynamically, so they land in a chunk of their own fetched only when the map draws, and the
// extension is registered once.
let lib: Promise<any> | null = null

export function loadMapLib (): Promise<any> {
    if (!lib) {
        lib = Promise.all([import('cytoscape'), import('cytoscape-elk')]).then(([{ default: cytoscape }, { default: cytoscapeElk }]) => {
            cytoscape.use(cytoscapeElk)
            return cytoscape
        })
        lib.catch(() => { lib = null })
    }
    return lib
}
