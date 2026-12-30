// The text of a confirmation that has more than one subject: a paragraph for each. The dialog shows it as text, so a name in
// it is never read as HTML; the class keeps the empty lines between the paragraphs and is declared in App.vue.

export const PARAGRAPHS = { htmlContainer: 'confirmation-paragraphs' }

export function joinParagraphs (...parts: (string | false | null | undefined)[]): string {
    return parts.filter(Boolean).join('\n\n')
}
