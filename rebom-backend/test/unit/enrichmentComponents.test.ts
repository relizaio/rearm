import { describe, it, expect } from 'vitest';
import { flatForEnrichment, withEnrichedComponents } from '../../src/services/bom/enrichmentComponents';

/** The flat list for the enrichment command and the way of its answer back into the tree. */

const lib = (name: string, extra: any = {}) => ({ type: 'library', name, version: '1.0.0', purl: `pkg:npm/${name}@1.0.0`, 'bom-ref': name, ...extra });
const source = () => ({
    bomFormat: 'CycloneDX', specVersion: '1.6', version: 1,
    metadata: { component: { type: 'application', name: 'app', 'bom-ref': 'app', components: [lib('in-root')] } },
    components: [lib('a', { components: [lib('a1', { components: [lib('a2')] }), { type: 'library', name: 'plain' }] }), lib('b', { components: [] })]
});
/** An answer as the command writes it: the document that was sent, with licenses. */
const answerTo = (sent: any) => {
    const answer = structuredClone(sent.bom);
    answer.components.forEach((c: any) => { if (c.purl) c.licenses = [{ license: { id: 'MIT' } }]; });
    return answer;
};

describe('the enrichment of nested components', () => {
    it('sends every component once, without what it holds, and the root without what it holds', () => {
        const sent = flatForEnrichment(source())!;
        expect(sent.bom.components.map((c: any) => c.name)).toStrictEqual(['a', 'b', 'in-root', 'a1', 'a2', 'plain']);
        expect(JSON.stringify(sent.bom.components)).not.toContain('"components"');
        expect(sent.bom.metadata.component).toStrictEqual({ type: 'application', name: 'app', 'bom-ref': 'app' });
    });

    it('leaves a document without nesting to the command as it is', () => {
        expect(flatForEnrichment({ components: [lib('a', { components: [] })] })).toBeNull();
    });

    it('puts the answer back where each component was', () => {
        const sent = flatForEnrichment(source())!;
        const mit = { licenses: [{ license: { id: 'MIT' } }] };
        const out = withEnrichedComponents(sent, answerTo(sent));
        expect(out.metadata.component.components).toStrictEqual([lib('in-root', mit)]);
        expect(out.components).toStrictEqual([
            lib('a', { ...mit, components: [lib('a1', { ...mit, components: [lib('a2', mit)] }), { type: 'library', name: 'plain' }] }),
            lib('b', mit)
        ]);
    });

    it('answers the whole document of the command, its root included, with the tree of the source', () => {
        const sent = flatForEnrichment(source())!;
        const answer = answerTo(sent);
        answer.serialNumber = 'urn:uuid:answered';
        answer.metadata.component.licenses = [{ license: { id: 'ISC' } }];
        const tree = withEnrichedComponents(sent, answerTo(sent));
        expect(withEnrichedComponents(sent, answer)).toStrictEqual({
            ...tree,
            serialNumber: 'urn:uuid:answered',
            metadata: { component: { ...tree.metadata.component, licenses: [{ license: { id: 'ISC' } }] } }
        });
    });

    it('takes what a component holds from the document, never from the answer', () => {
        const sent = flatForEnrichment(source())!;
        const answer = answerTo(sent);
        answer.components[1].components = [lib('slipped-in')];
        answer.metadata.component.components = [lib('slipped-in')];
        const out = withEnrichedComponents(sent, answer);
        expect(JSON.stringify(out)).not.toContain('slipped-in');
        expect(out.metadata.component.components).toHaveLength(1);
    });

    it.each([
        ['two entries swapped', (a: any) => { [a.components[3], a.components[4]] = [a.components[4], a.components[3]]; }],
        ['one entry missing', (a: any) => { a.components.pop(); }],
        ['one entry added', (a: any) => { a.components.push(lib('more')); }],
        ['no list', (a: any) => { delete a.components; }],
        ['an entry that is no object', (a: any) => { a.components[0] = null; }],
        ['another purl', (a: any) => { a.components[2].purl = 'pkg:npm/other@1.0.0'; }],
        ['another bom-ref', (a: any) => { a.components[2]['bom-ref'] = 'other'; }],
        ['another name', (a: any) => { a.components[2].name = 'other'; }],
        ['another version', (a: any) => { a.components[2].version = '2.0.0'; }],
        ['another root', (a: any) => { a.metadata.component.name = 'other'; }]
    ])('refuses an answer with %s', (_what, change) => {
        const sent = flatForEnrichment(source())!;
        const answer = answerTo(sent);
        change(answer);
        expect(() => withEnrichedComponents(sent, answer)).toThrow(/the SBOM stays as it is/);
    });
});
