import { describe, expect, it } from 'vitest';
import { listeningOn, listenHostFrom } from '../../src/listenHost';

describe('listenHostFrom', () => {
    it.each([
        ['absent', {}, undefined],
        ['empty', { LISTEN_HOST: '' }, undefined],
        ['an IPv4 address', { LISTEN_HOST: '10.1.2.3' }, '10.1.2.3'],
        ['an IPv6 address', { LISTEN_HOST: 'fd00::5' }, 'fd00::5']
    ])('%s', (_name, env, expected) => {
        expect(listenHostFrom(env)).toBe(expected);
    });

    it.each([
        'localhost', '[::1]', 'fe80::1%eth0', '0.0.0.0', '::', '0:0::0', '::ffff:0.0.0.0',
        '10.1.2.3:80', ' ', ' 10.1.2.3', '10.1.2'
    ])('refuses "%s"', (value) => {
        expect(() => listenHostFrom({ LISTEN_HOST: value }))
            .toThrow(new Error(`LISTEN_HOST must be an IP address (not 0.0.0.0 or ::); got: ${value}`));
    });
});

describe('listeningOn', () => {
    it.each([
        ['http://10.42.0.7:4000/', 'listening on 10.42.0.7:4000'],
        ['http://[fd00::5]:4000/', 'listening on [fd00::5]:4000'],
        ['http://localhost:4000/', 'listening on every address, port 4000'],
        ['http://0.0.0.0:4000/', 'listening on every address, port 4000']
    ])('%s', (url, line) => {
        expect(listeningOn(url)).toBe(line);
    });
});
