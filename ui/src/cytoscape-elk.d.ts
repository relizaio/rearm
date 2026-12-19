// cytoscape-elk ships no types: its default export registers the elk layout on a Cytoscape library.
declare module 'cytoscape-elk' {
    const register: (cytoscape: any) => void
    export default register
}
