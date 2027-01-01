import { describe, it, expect } from 'vitest';
import * as fs from 'fs';
import * as path from 'path';
import { PUBLIC_KEY_ERROR_LINE } from '../../src/services/encryptionService';

/** FDAW-583 3.1: rebom's startup and encryption texts are plain ASCII (operators grep these lines). */
describe('FDAW-583 startup text is ASCII', () => {
    const files = ['src/services/encryptionService.ts', 'src/startup.ts', 'src/services/integrationService.ts'];

    it.each(files)('%s has no character outside x00-x7F', (rel) => {
        const text = fs.readFileSync(path.resolve(__dirname, '../..', rel), 'utf8');
        const offending = text.split('\n')
            .map((line, i) => ({ line: i + 1, text: line }))
            .filter((l) => /[^\x00-\x7F]/.test(l.text))
            .map((l) => l.line);
        expect(offending, `non-ASCII on lines ${offending.join(', ')}`).toEqual([]);
    });

    it('PUBLIC_KEY_ERROR_LINE is ASCII', () => {
        expect(PUBLIC_KEY_ERROR_LINE).toMatch(/^[\x00-\x7F]+$/);
    });
});
