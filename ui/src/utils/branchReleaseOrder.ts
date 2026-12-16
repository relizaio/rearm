// The order a branch's release list renders in. The store keeps one array of every release it has
// loaded, in the order they happened to arrive: ADD_RELEASES appends a refreshed page at the end and
// ADD_RELEASE puts a release it had not seen at the front. A release loaded on its own (a release
// page, an instance) and missing from the branch's latest page (the server returns the newest 300)
// therefore stayed ahead of every refreshed one, so an old release could top the list after a
// refresh such as auto-integrate's.
//
// The server's page is the order (version order, ingested line order first). Releases the page did
// not carry are placed by their creation date: one created after the newest release of the page
// (created here since the refresh) goes first, newest first; any other (older than the page) goes
// last, newest first. With no page fetched for the branch, the store order is kept as before.

function createdAt (release: any): number {
    const t = release && release.createdDate ? new Date(release.createdDate).getTime() : NaN
    return Number.isNaN(t) ? -Infinity : t
}

export function orderBranchReleases (releases: any[], pageOrder?: string[] | null): any[] {
    if (!pageOrder || !pageOrder.length) return releases.slice()
    const rank = new Map<string, number>()
    pageOrder.forEach((uuid, i) => rank.set(uuid, i))
    const known: any[] = []
    const unknown: any[] = []
    for (const r of releases) (rank.has(r.uuid) ? known : unknown).push(r)
    known.sort((a, b) => (rank.get(a.uuid) as number) - (rank.get(b.uuid) as number))
    const newestKnown = known.reduce((m, r) => Math.max(m, createdAt(r)), -Infinity)
    const byCreatedDesc = (a: any, b: any) => createdAt(b) - createdAt(a)
    const newer = unknown.filter((r) => createdAt(r) > newestKnown).sort(byCreatedDesc)
    const older = unknown.filter((r) => !(createdAt(r) > newestKnown)).sort(byCreatedDesc)
    return [...newer, ...known, ...older]
}
