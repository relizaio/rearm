import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import validateBom from '../../src/validateBom';
import { redactForPreview, REDACTED } from '../../src/services/cbom/secretMaterial';
import { BomValidationError } from '../../src/types/errors';
import { logger } from '../../src/logger';
import { readFixture, pemBodyLines, pkcs8Block, sec1Block } from './cbomFixtureSupport';

// CBOM-3 architecture 4.5: validation error previews are built from a redacted copy of the failing node,
// so a secret value reaches neither the log, nor the error message, nor its details. Key material comes
// from the fixtures (generated test keys) and is only checked for absence.

const logSpies: any[] = [];
beforeEach(() => {
    for (const level of ['trace', 'debug', 'info', 'warn', 'error', 'fatal'] as const) logSpies.push(vi.spyOn(logger, level));
});
afterEach(() => {
    while (logSpies.length) logSpies.pop().mockRestore();
});

function serialize(value: unknown): string {
    return JSON.stringify(value, (_k, v) => (v instanceof Error ? { name: v.name, message: v.message, ...(v as any) } : v));
}

function loggedText(): string {
    return logSpies.flatMap((s) => s.mock.calls).map((args: any[]) => serialize(args)).join('\n');
}

async function rejection(doc: any): Promise<BomValidationError> {
    const err = await validateBom(doc).then(() => null, (e) => e);
    expect(err).toBeInstanceOf(BomValidationError);
    return err as BomValidationError;
}

/** The three places a preview reaches: the message, the details and the log. */
async function surfaces(doc: any): Promise<{ message: string; details: string; log: string; errors: any[] }> {
    const err = await rejection(doc);
    const errors = (err as any).details?.validationErrors ?? [];
    return { message: err.message, details: serialize((err as any).details), log: loggedText(), errors };
}

describe('a secret value in a failing material node (4.5 case 1)', () => {
    it('message, details and log carry [redacted], never the value; the type stays visible', async () => {
        const doc = readFixture('secret/secret-value.cdx.json');
        const rcmp = doc.components[0].cryptoProperties.relatedCryptoMaterialProperties;
        const value = rcmp.value;
        rcmp.unexpectedMember = 'x';
        const s = await surfaces(doc);
        for (const [where, text] of [['message', s.message], ['details', s.details], ['log', s.log]]) {
            expect(text.includes(value), `the value of secret/secret-value.cdx.json in the ${where}`).toBe(false);
            expect(text, where).toContain(REDACTED);
        }
        const preview = s.errors.find((e) => e.instancePath === '/components/0/cryptoProperties/relatedCryptoMaterialProperties');
        expect(preview).toBeDefined();
        expect(preview.actualValue).toContain('"type":"private-key"');
        expect(preview.actualValue).toContain(`"value":"${REDACTED}"`);
    });
});

describe('an enum diagnostic survives (4.5 case 2)', () => {
    function withType(type: string): any {
        const doc = readFixture('secret/secret-value.cdx.json');
        doc.components[1].cryptoProperties.relatedCryptoMaterialProperties.type = type;
        return doc;
    }

    it('an unknown 10-character type is shown', async () => {
        const s = await surfaces(withType('weirdtypex'));
        const e = s.errors.find((x) => x.instancePath === '/components/1/cryptoProperties/relatedCryptoMaterialProperties/type');
        expect(e.actualValue).toBe('weirdtypex');
    });

    it('a 60-character type is redacted', async () => {
        const long = 't'.repeat(60);
        const s = await surfaces(withType(long));
        const e = s.errors.find((x) => x.instancePath === '/components/1/cryptoProperties/relatedCryptoMaterialProperties/type');
        expect(e.actualValue).toBe(REDACTED);
        expect(s.message).not.toContain(long);
        expect(s.log).not.toContain(long);
    });
});

describe('a key block in a description and in a property (4.5 case 3)', () => {
    it('none of the base64 lines of either block reaches the message, the details or the log', async () => {
        const doc = readFixture('secret/key-block-in-string.cdx.json');
        doc.components[1].components[0].unexpectedMember = 'x';
        doc.components[0].unexpectedMember = 'x';
        const s = await surfaces(doc);
        const lines = [...pemBodyLines(sec1Block()), ...pemBodyLines(pkcs8Block())];
        expect(lines.length).toBeGreaterThan(1);
        for (const line of lines) {
            for (const [where, text] of [['message', s.message], ['details', s.details], ['log', s.log]]) {
                expect(text.includes(line), `a key line of secret/key-block-in-string.cdx.json in the ${where}`).toBe(false);
            }
        }
    });

    it('redactForPreview on the two components: description and property value redacted, names kept', () => {
        const doc = readFixture('secret/key-block-in-string.cdx.json');
        const nested = redactForPreview(doc.components[1].components[0], ['components', '1', 'components', '0']);
        expect(nested.description).toBe(REDACTED);
        expect(nested.name).toBe('ECDSA-P-256');
        expect(nested.cryptoProperties).toStrictEqual({ assetType: 'algorithm', algorithmProperties: { primitive: 'signature' } });
        const holder = redactForPreview(doc.components[0], ['components', '0']);
        expect(holder.properties[0].value).toBe(REDACTED);
        expect(holder.properties[0].name).toBe('sample:config');
        expect(holder.name).toBe('lib-keyholder');
    });

    it('redactForPreview: a scalar under cryptoProperties is redacted from its path; numbers, booleans and null stay', () => {
        expect(redactForPreview('opaque', ['components', '0', 'cryptoProperties', 'relatedCryptoMaterialProperties', 'value'])).toBe(REDACTED);
        expect(redactForPreview('gcm', ['components', '0', 'cryptoProperties', 'algorithmProperties', 'mode'])).toBe('gcm');
        expect(redactForPreview(['encrypt'], ['components', '0', 'cryptoProperties', 'algorithmProperties', 'cryptoFunctions'])).toStrictEqual(['encrypt']);
        expect(redactForPreview({ size: 256, flag: true, none: null, oid: '1.2.3' }, ['components', '0', 'cryptoProperties'])).toStrictEqual({ size: 256, flag: true, none: null, oid: REDACTED });
    });
});

describe('an error outside any crypto node (4.5 case 4)', () => {
    it('an invalid component type on a library: the preview is the value, as before', async () => {
        const doc = readFixture('secret/bare-pem-header.cdx.json');
        doc.components[0].type = 'not-a-type';
        const s = await surfaces(doc);
        const e = s.errors.find((x) => x.instancePath === '/components/0/type');
        expect(e).toBeDefined();
        expect(e.actualValue).toBe('not-a-type');
    });
});
