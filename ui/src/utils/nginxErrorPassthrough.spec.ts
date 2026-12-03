import { describe, expect, it } from 'vitest'
import { existsSync, readFileSync } from 'fs'
import { fileURLToPath } from 'url'

// TPF-49: the UI nginx passes every upstream answer through as sent (status, headers, body), and
// keeps its branded pages for its own errors only, the server-down page above all. The behaviour
// is checked through nginx itself by ui/nginx/test/error-passthrough.sh in CI; this spec pins the
// template's shape so a later edit cannot bring the interception back in one location.
const read = (f: string) => readFileSync(fileURLToPath(new URL(f, import.meta.url)), 'utf8')
const template = read('../../nginx/default.conf.template')

interface Directive { name: string, args: string, block: string[] }

// A line reader for the template: comments dropped (the template has no # inside a quoted value),
// a stack of block names (upstream, server, location <prefix>), and each `<name> <args>;` line taken
// as a directive of the innermost block. The ${KEYCLOAK_...} placeholder lines carry no ; and are skipped.
function directivesOf (text: string): { directives: Directive[], locations: string[] } {
    const directives: Directive[] = []
    const locations: string[] = []
    const stack: string[] = []
    for (const raw of text.split('\n')) {
        const line = raw.replace(/#.*$/, '').trim()
        if (!line) continue
        const open = line.match(/^(.*?)\s*\{$/)
        if (open) {
            const head = open[1].trim().split(/\s+/)
            const name = head[0] === 'location' ? `location ${head.slice(1).join(' ')}` : head[0]
            stack.push(name)
            if (head[0] === 'location') locations.push(head.slice(1).join(' '))
            continue
        }
        if (line === '}') {
            stack.pop()
            continue
        }
        const directive = line.match(/^(\S+)\s*(.*?);$/)
        if (directive) directives.push({ name: directive[1], args: directive[2], block: [...stack] })
    }
    expect(stack).toEqual([])
    return { directives, locations }
}

const { directives, locations } = directivesOf(template)
const innermost = (d: Directive) => d.block[d.block.length - 1]
const inLocation = (d: Directive) => d.block.some(b => b.startsWith('location '))

// The seventeen locations that proxy, in file order: the main server's fifteen (architecture 3.3,
// /api/programmatic from PFA-2, and from TPF-288 the programmatic upload path and its internal
// credential check), then the TEA-only server's two for custom domains (TPF-148).
const PROXIED = [
    '/v1', '/api', '/api/programmatic', '= /api/programmatic/graphql', '= /_upload_check',
    '/tea', '/.well-known/tea', '/graphql',
    '/kauth', '/kauth/admin/Reliza', '/kauth/admin/realms/Reliza', '/kauth/admin/serverinfo',
    '/kauth/realms/Reliza', '/kauth/resources', '/kauth/js',
    '^~ /tea/', '= /.well-known/tea',
]

describe('the UI nginx template passes upstream answers through (TPF-49)', () => {
    it('has exactly one proxy_intercept_errors, at server level, set to off', () => {
        const found = directives.filter(d => d.name === 'proxy_intercept_errors')
        expect(found).toHaveLength(1)
        expect(innermost(found[0])).toBe('server')
        expect(inLocation(found[0])).toBe(false)
        expect(found[0].args).toBe('off')
    })

    it('proxies from exactly the seventeen locations, none with its own intercept switch or error_page', () => {
        const proxied = directives.filter(d => d.name === 'proxy_pass').map(d => innermost(d))
        expect(proxied).toEqual(PROXIED.map(p => `location ${p}`))
        for (const location of locations) {
            const own = directives.filter(d => innermost(d) === `location ${location}`)
            expect(own.filter(d => d.name === 'proxy_intercept_errors'), location).toEqual([])
            expect(own.filter(d => d.name === 'error_page'), location).toEqual([])
        }
    })

    it('keeps the server-down page at server level, sends 401 to the upload refusal, and every other error_page names a page that exists', () => {
        const pages = directives.filter(d => d.name === 'error_page')
        expect(pages.length).toBeGreaterThan(0)
        for (const page of pages) expect(innermost(page)).toBe('server')
        expect(pages.map(p => p.args.replace(/\s+/g, ' '))).toContain('502 503 504 /error_pages/server_down.html')
        // TPF-288: the one 401 nginx makes itself is a refused upload check; it is answered with the
        // backend's refusal, not with a page.
        const unauthorized = pages.filter(p => p.args.split(/\s+/)[0] === '401')
        expect(unauthorized.map(p => p.args)).toEqual(['401 = /_upload_refused'])
        for (const page of pages.filter(p => !unauthorized.includes(p))) {
            const target = page.args.split(/\s+/).pop() as string
            expect(target.startsWith('/error_pages/'), target).toBe(true)
            expect(existsSync(fileURLToPath(new URL(`../../public${target}`, import.meta.url))), target).toBe(true)
        }
    })

    it('serves the SPA for any unknown UI route', () => {
        const tryFiles = directives.filter(d => d.name === 'try_files' && innermost(d) === 'location /')
        expect(tryFiles.map(d => d.args)).toEqual(['$uri $uri/ /index.html'])
    })
})

describe('the programmatic API location waits PROGRAMMATIC_API_TIMEOUT seconds (PFA-2)', () => {
    const own = (location: string) => directives
        .filter(d => innermost(d) === `location ${location}`)
        .map(d => `${d.name} ${d.args}`)

    it('proxies /api/programmatic like /api, with the read and send timeouts from the variable', () => {
        expect(own('/api/programmatic')).toEqual(expect.arrayContaining([
            'proxy_pass http://backend',
            'proxy_connect_timeout 90',
            'proxy_read_timeout ${PROGRAMMATIC_API_TIMEOUT}',
            'proxy_send_timeout ${PROGRAMMATIC_API_TIMEOUT}',
        ]))
        expect(own('/api')).toEqual(expect.arrayContaining(['proxy_read_timeout 90', 'proxy_send_timeout 90']))
    })

    it('uses the placeholder in four directives only: those two and their copies in the programmatic upload path', () => {
        const users = directives.filter(d => d.args.includes('PROGRAMMATIC_API_TIMEOUT'))
        expect(users.map(d => [innermost(d), d.name])).toEqual([
            ['location /api/programmatic', 'proxy_read_timeout'],
            ['location /api/programmatic', 'proxy_send_timeout'],
            ['location = /api/programmatic/graphql', 'proxy_read_timeout'],
            ['location = /api/programmatic/graphql', 'proxy_send_timeout'],
        ])
        expect(template.split('${PROGRAMMATIC_API_TIMEOUT}')).toHaveLength(5)
    })
})

describe('the TEA-only server block for custom domains (TPF-148)', () => {
    it('sizes the server name hash for hosts of up to 239 characters, once, at the top level', () => {
        const bucket = directives.filter(d => d.name === 'server_names_hash_bucket_size')
        expect(bucket.map(d => [d.block.length, d.args])).toEqual([[0, '512']])
        expect(read('../../nginx/nginx.conf')).not.toMatch(/server_names_hash_bucket_size/)
    })

    it('names the custom hosts from TEA_CUSTOM_DOMAINS and keeps the main server the default', () => {
        expect(directives.filter(d => d.name === 'server_name').map(d => d.args))
            .toEqual(['localhost', '${TEA_CUSTOM_DOMAINS}'])
        // HTTP/1.x only (no http2, quic or ssl parameter). The upload map at the top of the template
        // does not rest on this: it classifies any other protocol as large (TPF-288). Enabling HTTP/2
        // makes every request on the two upload paths checked and counted, so it is a decision first.
        expect(directives.filter(d => d.name === 'listen').map(d => d.args)).toEqual(['80 default_server', '80'])
    })

    it('proxies only /tea/ and /.well-known/tea to the backend and answers 404 to everything else', () => {
        expect(locations.slice(-4)).toEqual(['^~ /tea/', '= /.well-known/tea', '= /tea', '/'])
        const teaProxies = directives.filter(d => d.name === 'proxy_pass'
            && ['location ^~ /tea/', 'location = /.well-known/tea'].includes(innermost(d)))
        expect(teaProxies.map(d => d.args)).toEqual(['http://backend', 'http://backend'])
        // Every return of the template, in file order, as its block path below server and its status:
        // the upload check and refusal of the main server (TPF-288), then the TEA block's two 404s.
        expect(directives.filter(d => d.name === 'return').map(d => [d.block.slice(1).join(' > '), d.args.split(/\s+/)[0]]))
            .toEqual([
                ['location = /_upload_check > if', '204'],
                ['location = /_upload_refused > if', '503'],
                ['location = /_upload_refused > if', '429'],
                ['location = /_upload_refused', '401'],
                ['location = /tea', '404'],
                ['location /', '404'],
            ])
    })

    it('pins X-Forwarded-Host to the routed host in its two TEA locations, and nowhere else (TPF-150)', () => {
        const xfh = directives.filter(d => d.name === 'proxy_set_header' && /^X-Forwarded-Host\s/i.test(d.args))
        expect(xfh.map(d => [innermost(d), d.args.replace(/\s+/g, ' ')]))
            .toEqual([['location ^~ /tea/', 'X-Forwarded-Host $host'], ['location = /.well-known/tea', 'X-Forwarded-Host $host']])
    })
})

describe('large uploads only on the two upload paths, with an upload limit and a key check (TPF-288)', () => {
    const own = (location: string) => directives.filter(d => innermost(d) === `location ${location}`)
    const teaStart = template.lastIndexOf('\nserver {')
    const main = directivesOf(template.slice(0, teaStart)).directives
    const tea = directivesOf(template.slice(teaStart)).directives
    const startScript = read('../../nginx/nginx_start.sh')
    const UPLOAD_PATHS = ['location = /api/programmatic/graphql', 'location /graphql']

    it('sets the body size six times: 1m for the main server, MAX_BODY_SIZE in five locations, none in the TEA block', () => {
        const sizes = directives.filter(d => d.name === 'client_max_body_size')
        expect(sizes.map(d => [d.block.join(' > '), d.args])).toEqual([
            ['server', '1m'],
            ['server > location / > location /error_pages/', '${MAX_BODY_SIZE}'],
            ['server > location = /api/programmatic/graphql', '${MAX_BODY_SIZE}'],
            ['server > location = /_upload_check', '${MAX_BODY_SIZE}'],
            ['server > location = /_upload_refused', '${MAX_BODY_SIZE}'],
            ['server > location /graphql', '${MAX_BODY_SIZE}'],
        ])
        expect(main.filter(d => d.name === 'client_max_body_size')).toHaveLength(6)
        expect(tea.filter(d => d.name === 'client_max_body_size')).toEqual([])
        expect(template.split('${MAX_BODY_SIZE}')).toHaveLength(6)
    })

    it('leaves the body size to the template: nginx_start.sh neither sets it nor edits the templates', () => {
        expect(startScript).not.toMatch(/client_max_body_size/)
        expect(startScript.split('\n').filter(l => /sed\s+-i/.test(l) && l.includes('/etc/nginx/templates'))).toEqual([])
    })

    it('exports each variable the start script sets, so that the entrypoint substitutes it', () => {
        const lines = startScript.split('\n')
        for (const exported of ['export MAX_BODY_SIZE', 'export MAX_CONCURRENT_UPLOADS_PER_CLIENT',
            'export UPLOAD_KEY_CHECK UPLOAD_KEY_CHECK_URI']) {
            expect(lines.filter(l => l === exported), exported).toHaveLength(1)
        }
    })

    it('keeps the programmatic upload path a copy of /api/programmatic, plus the size, the limit and the check', () => {
        const added = ['client_max_body_size', 'limit_conn', 'auth_request', 'auth_request_set']
        const exact = own('= /api/programmatic/graphql').filter(d => !added.includes(d.name))
        expect(exact.map(d => `${d.name} ${d.args}`)).toEqual(own('/api/programmatic').map(d => `${d.name} ${d.args}`))
        expect(own('/api/programmatic').map(d => d.name)).not.toContain('auth_request')
    })

    it('checks the credential on the programmatic upload path only, through the internal check location', () => {
        const checks = directives.filter(d => d.name === 'auth_request')
        expect(checks.map(d => [innermost(d), d.args])).toEqual([['location = /api/programmatic/graphql', '${UPLOAD_KEY_CHECK_URI}']])
        for (const location of ['= /_upload_check', '= /_upload_refused']) {
            expect(own(location).filter(d => d.name === 'internal').map(d => d.args), location).toEqual([''])
        }
        expect(directives.filter(d => d.name === 'proxy_pass' && innermost(d) === 'location = /_upload_check').map(d => d.args))
            .toEqual(['http://backend/api/programmatic/upload/check'])
        const sets = own('= /api/programmatic/graphql').filter(d => d.name === 'auth_request_set')
        expect(sets.map(d => d.args.split(/\s+/))).toEqual([
            ['$upload_check_backend', '$upstream_http_x_rearm_upload_check'],
            ['$upload_refusal_status', '$upstream_http_x_rearm_refusal_status'],
            ['$upload_refusal_body', '$upstream_http_x_rearm_refusal_body'],
            ['$upload_refusal_cache', '$upstream_http_cache_control'],
            ['$upload_refusal_retry_after', '$upstream_http_retry_after'],
            ['$upload_refusal_remaining', '$upstream_http_x_rate_limit_remaining'],
        ])
    })

    it('has no other way for nginx to answer 401 or to stream a body', () => {
        const forbidden = directives.filter(d => d.name.startsWith('auth_basic') || d.name.startsWith('auth_jwt')
            || d.name === 'proxy_request_buffering')
        expect(forbidden.map(d => d.name)).toEqual([])
    })

    it('counts uploads in exactly the two upload locations, in one zone, and refuses with 429', () => {
        const limits = directives.filter(d => d.name === 'limit_conn')
        expect(limits.map(d => [innermost(d), d.args.replace(/\s+/g, ' ')]))
            .toEqual(UPLOAD_PATHS.map(p => [p, 'uploads ${MAX_CONCURRENT_UPLOADS_PER_CLIENT}']))
        expect(directives.filter(d => d.name === 'limit_conn_zone').map(d => [d.block.length, d.args]))
            .toEqual([[0, '$upload_conn_key zone=uploads:1m']])
        expect(main.filter(d => d.name === 'limit_conn_status').map(d => [d.block.join(' > '), d.args])).toEqual([['server', '429']])
        expect(template.split('${MAX_CONCURRENT_UPLOADS_PER_CLIENT}')).toHaveLength(3)
    })

    it('classifies by protocol, Transfer-Encoding and at most six digits of length, closed by default', () => {
        const lines = template.split('\n')
        const open = 'map "$server_protocol|$http_transfer_encoding|$content_length" $upload_large {'
        const start = lines.indexOf(open)
        expect(start, 'the $upload_large map opening line').toBeGreaterThanOrEqual(0)
        const end = lines.indexOf('}', start)
        const entries = lines.slice(start + 1, end).map(l => l.trim()).filter(l => l && !l.startsWith('#'))
        expect(entries).toEqual(['default 1;', '"~^HTTP/1\\.[01]\\|\\|[0-9]{0,6}$" 0;'])
        expect(lines).toContain('    "~^HTTP/1\\.[01]\\|\\|[0-9]{0,6}$" 0;')
        expect(lines.filter(l => l.trim().startsWith('map ')).map(l => l.trim())).toEqual([
            open, 'map $upload_large $upload_conn_key {',
        ])
    })

    it('keys the upload limit by the TCP peer address for large requests and by nothing for small ones', () => {
        const lines = template.split('\n')
        const open = 'map $upload_large $upload_conn_key {'
        const start = lines.indexOf(open)
        expect(start, 'the $upload_conn_key map opening line').toBeGreaterThanOrEqual(0)
        const end = lines.indexOf('}', start)
        const entries = lines.slice(start + 1, end).map(l => l.trim().replace(/\s+/g, ' ')).filter(l => l && !l.startsWith('#'))
        expect(entries).toEqual(['default "";', '1 $binary_remote_addr;'])
        expect(template.split('$binary_remote_addr')).toHaveLength(2)
    })

    it('gives the check location exactly these directives and conditions, nothing else', () => {
        const mine = (name: string) => directives
            .filter(d => d.block.includes(`location = ${name}`))
            .map(d => `${d.block.slice(d.block.indexOf(`location = ${name}`) + 1).join(' > ')}|${d.name} ${d.args.replace(/\s+/g, ' ')}`.replace(/^\|/, ''))
        expect(mine('/_upload_check')).toEqual([
            'internal ',
            'client_max_body_size ${MAX_BODY_SIZE}',
            'if|return 204',
            'proxy_pass http://backend/api/programmatic/upload/check',
            'proxy_pass_request_body off',
            'proxy_set_header Content-Length ""',
            'proxy_http_version 1.1',
            'proxy_set_header Connection ""',
            'proxy_set_header Host $host',
            'proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for',
            'proxy_set_header X-Forwarded-Proto $http_x_forwarded_proto',
            'proxy_connect_timeout 90',
            'proxy_read_timeout 90',
            'proxy_send_timeout 90',
        ])
        expect(template).toContain('        if ($upload_large = 0) {\n            return 204;\n        }\n')
    })

    it('says in the comment above the check location what each answer of the check does, as the rows of upload-check-answers.sh pin', () => {
        const start = template.indexOf('    # The credential check of a large programmatic upload')
        const comment = template.slice(start, template.indexOf('    location = /_upload_check {')).replace(/\n\s*#\s*/g, ' ')
        expect(start).toBeGreaterThan(0)
        expect(comment).toContain('The backend answers 204 for a valid credential and 401 for a refused one, with the X-Rearm-Upload-Check marker on both.')
        expect(comment).toContain('auth_request admits on any 2xx and reads the marker only on a 401 (/_upload_refused)')
        expect(comment).toContain('a 2xx without the marker admits the upload too.')
        expect(comment).toContain('A 403 is refused with nginx\'s 403 page;')
        expect(comment).toContain('every other status (a fault, a 405, a redirect, an unreachable or silent backend) makes nginx answer 500')
    })

    it('gives the refusal location exactly these directives and conditions, in this order', () => {
        const mine = directives
            .filter(d => d.block.includes('location = /_upload_refused'))
            .map(d => `${d.block.slice(d.block.indexOf('location = /_upload_refused') + 1).join(' > ')}|${d.name} ${d.args.replace(/\s+/g, ' ')}`.replace(/^\|/, ''))
        expect(mine).toEqual([
            'internal ',
            'client_max_body_size ${MAX_BODY_SIZE}',
            'default_type application/json',
            'add_header Cache-Control $upload_refusal_cache always',
            'add_header Retry-After $upload_refusal_retry_after always',
            'add_header X-Rate-Limit-Remaining $upload_refusal_remaining always',
            'if|return 503 \'{"error":"upload_check_unavailable","error_description":"this ReARM backend does not answer '
                + 'the upload key check; upgrade the backend or set UPLOAD_KEY_CHECK=false on the UI"}\'',
            'if|return 429 $upload_refusal_body',
            'return 401 $upload_refusal_body',
        ])
        const at = (text: string) => template.indexOf(text)
        const marker = at('        if ($upload_check_backend = "") {\n            return 503 ')
        const limited = at('        if ($upload_refusal_status = 429) {\n            return 429 $upload_refusal_body;\n        }\n')
        expect(marker).toBeGreaterThan(0)
        expect(limited).toBeGreaterThan(marker)
        expect(at('        return 401 $upload_refusal_body;\n')).toBeGreaterThan(limited)
    })

    it('does not enable HTTP/2 or HTTP/3, in the template or in nginx.conf', () => {
        const http2 = (name: string) => name === 'http2' || name === 'http3' || name.startsWith('quic')
        expect(directives.filter(d => http2(d.name)).map(d => d.name)).toEqual([])
        const conf = read('../../nginx/nginx.conf').split('\n')
            .map(l => l.replace(/#.*$/, '').trim()).filter(l => l)
            .map(l => l.split(/[\s;{]+/)[0])
        expect(conf.filter(http2)).toEqual([])
    })

    it('leaves the TEA block without the upload limit, the check or an error_page', () => {
        expect(tea.filter(d => ['limit_conn', 'auth_request', 'error_page'].includes(d.name))).toEqual([])
    })
})
