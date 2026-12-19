/** "1 finding", "2 findings", "0 findings": a count and its noun in the right number (FDAW-403). */
export function countNoun (n: number, singular: string, plural: string = singular + 's'): string {
    return n + ' ' + (n === 1 ? singular : plural)
}
