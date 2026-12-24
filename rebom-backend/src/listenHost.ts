import { BlockList, isIP } from 'net';

// The unspecified addresses, in any spelling and also as an IPv4-mapped IPv6 address.
const UNSPECIFIED = new BlockList();
UNSPECIFIED.addAddress('0.0.0.0', 'ipv4');
UNSPECIFIED.addAddress('::', 'ipv6');

/**
 * The address LISTEN_HOST names, or undefined (every address) when it is absent or empty. Throws
 * for anything but one IP address without brackets, zone or port; 0.0.0.0 and :: are refused.
 */
export function listenHostFrom(env: { LISTEN_HOST?: string }): string | undefined {
    const host = env.LISTEN_HOST;
    if (host === undefined || host === '') return undefined;
    const family = isIP(host);
    if (family === 0 || host.includes('%') || UNSPECIFIED.check(host, family === 6 ? 'ipv6' : 'ipv4')) {
        throw new Error(`LISTEN_HOST must be an IP address (not 0.0.0.0 or ::); got: ${host}`);
    }
    return host;
}

/**
 * The start line for the url startGraphqlHttp returns. Apollo builds that url from the address of
 * the bound socket and writes localhost for ::, and a listen host is never a name; 0.0.0.0 is what
 * Node opens without a host where the system has no IPv6.
 */
export function listeningOn(url: string): string {
    const { hostname, host, port } = new URL(url);
    return hostname === 'localhost' || hostname === '0.0.0.0'
        ? `listening on every address, port ${port}`
        : `listening on ${host}`;
}
