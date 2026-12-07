// TPF-288: the backend and Keycloak stand-in of upload-paths.sh, run with node. Port 8086 stands in for
// the backend, 9080 for Keycloak.
//
// - GET /api/programmatic/upload/check (the upload key check) answers by the Authorization header:
//   Bearer stub-good: 204 with the marker; Bearer stub-limited: 401 with the marker, Retry-After 7,
//   refusal status 429 and the limiter's body; Bearer stub-old: 401 with WWW-Authenticate and no
//   marker (a backend without the check); Bearer stub-broken: 500; Bearer stub-hang: never answers;
//   Bearer stub-redirect: 302; Bearer stub-slow-good: 204 with the marker after four seconds; Bearer stub-ok-nomarker:
//   200 text/html without the marker (a 2xx from something that is not the check); Bearer stub-method: 405 with the
//   marker and Allow: GET (the backend's answer to a method it does not take); Bearer stub-forbidden: 403 with the
//   marker; Bearer stub-reset: closes the connection without an answer; Bearer stub-answer-<status>-<m or n>: that status
//   (three digits) with the marker (m) or without it (n); anything else, none included: 401
//   with the marker, WWW-Authenticate, Cache-Control no-store, X-Rate-Limit-Remaining 42, refusal
//   status 401 and a JSON refusal body.
// - POST /api/programmatic/graphql and POST /graphql answer 200 with the number of body bytes and their
//   SHA-256, after the delay in milliseconds a request names in X-Stub-Delay-Ms (none: at once).
// - Everything else answers 200 with {"stub":"backend"} or {"stub":"keycloak"}.
// - Every request is logged, once its body has been read and before it is answered, as one line
//   appended to the file STUB_LOG names: <tag> <method> <path> <body bytes> <auth|noauth>, where the
//   tag is the X-Stub-Tag header ("-" without it). nginx forwards the client's headers to the check and
//   to the upload alike, so the script tells its requests apart by the tag. The write is synchronous:
//   when a client has its answer, the lines of its request are in the file.
const http = require('http')
const crypto = require('crypto')
const fs = require('fs')

const LOG = process.env.STUB_LOG
// The headers nginx sent to the stand-in, one line per request, beside the log: <tag> <method> <path> then
// host, x-forwarded-for, x-forwarded-proto, connection, content-length and transfer-encoding (- when absent),
// then the HTTP version of the request.
const HEADER_LOG = LOG + '.headers'

const MARKER = 'X-Rearm-Upload-Check'
const REFUSAL_STATUS = 'X-Rearm-Refusal-Status'
const REFUSAL_BODY = 'X-Rearm-Refusal-Body'
const CHECK_PATH = '/api/programmatic/upload/check'
const UPLOAD_PATHS = ['/api/programmatic/graphql', '/graphql']
const REFUSED_BODY = '{"error":"invalid_token","error_description":"stub refusal"}'
const LIMITED_BODY = '{"error":"Rate limit exceeded"}'

function check (req, res) {
    const auth = req.headers.authorization || ''
    let answer
    if (auth === 'Bearer stub-good') {
        res.writeHead(204, { [MARKER]: '1' })
        res.end()
    } else if (auth === 'Bearer stub-limited') {
        res.writeHead(401, {
            [MARKER]: '1', 'Retry-After': '7', [REFUSAL_STATUS]: '429', [REFUSAL_BODY]: LIMITED_BODY,
            'Content-Type': 'application/json',
        })
        res.end(LIMITED_BODY)
    } else if (auth === 'Bearer stub-old') {
        res.writeHead(401, { 'WWW-Authenticate': 'Bearer realm="rearm"', 'Content-Type': 'application/json' })
        res.end('{"error":"unauthorized"}')
    } else if (auth === 'Bearer stub-broken') {
        res.writeHead(500, { [MARKER]: '1', 'Content-Type': 'application/json' })
        res.end('{"stub":"broken"}')
    } else if (auth === 'Bearer stub-hang') {
        // never answers: the connection stays open until nginx gives up
    } else if (auth === 'Bearer stub-redirect') {
        res.writeHead(302, { Location: '/login' })
        res.end()
    } else if (auth === 'Bearer stub-ok-nomarker') {
        res.writeHead(200, { 'Content-Type': 'text/html' })
        res.end('<html>not the check</html>')
    } else if (auth === 'Bearer stub-method') {
        res.writeHead(405, { [MARKER]: '1', Allow: 'GET', 'Content-Type': 'application/json' })
        res.end('{"stub":"method"}')
    } else if (auth === 'Bearer stub-forbidden') {
        res.writeHead(403, { [MARKER]: '1', 'Content-Type': 'application/json' })
        res.end('{"stub":"forbidden"}')
    } else if (auth === 'Bearer stub-reset') {
        // closes the connection without answering
        req.socket.destroy()
    } else if ((answer = /^Bearer stub-answer-([0-9]{3})-([mn])$/.exec(auth))) {
        // Bearer stub-answer-<status>-<m or n>: that status, with the marker (m) or without it (n)
        res.writeHead(Number(answer[1]), answer[2] === 'm' ? { [MARKER]: '1', 'Content-Type': 'application/json' } : { 'Content-Type': 'application/json' })
        res.end('{"stub":"answer"}')
    } else if (auth === 'Bearer stub-slow-good') {
        setTimeout(() => {
            if (res.destroyed) return
            res.writeHead(204, { [MARKER]: '1' })
            res.end()
        }, 4000)
    } else {
        res.writeHead(401, {
            [MARKER]: '1', 'WWW-Authenticate': 'Bearer realm="rearm"', 'Cache-Control': 'no-store',
            'X-Rate-Limit-Remaining': '42', [REFUSAL_STATUS]: '401', [REFUSAL_BODY]: REFUSED_BODY,
            'Content-Type': 'application/json',
        })
        res.end(REFUSED_BODY)
    }
}

function serve (port, name) {
    http.createServer((req, res) => {
        req.on('error', () => {})
        res.on('error', () => {})
        const hash = crypto.createHash('sha256')
        let bytes = 0
        req.on('data', chunk => {
            bytes += chunk.length
            hash.update(chunk)
        })
        req.on('end', () => {
            const path = req.url.split('?')[0]
            const tag = req.headers['x-stub-tag'] || '-'
            fs.appendFileSync(LOG, `${tag} ${req.method} ${path} ${bytes} ${req.headers.authorization ? 'auth' : 'noauth'}\n`)
            const h = name => req.headers[name] || '-'
            fs.appendFileSync(HEADER_LOG, `${tag} ${req.method} ${path} host=${h('host')} xff=${h('x-forwarded-for')} ` +
                `proto=${h('x-forwarded-proto')} conn=${h('connection')} cl=${h('content-length')} te=${h('transfer-encoding')} ver=${req.httpVersion}\n`)
            if (name === 'backend' && path === CHECK_PATH && req.method === 'GET') {
                check(req, res)
            } else if (name === 'backend' && UPLOAD_PATHS.includes(path) && req.method === 'POST') {
                const body = JSON.stringify({ bytes, sha256: hash.digest('hex') })
                setTimeout(() => {
                    if (res.destroyed) return
                    res.writeHead(200, { 'Content-Type': 'application/json' })
                    res.end(body)
                }, Number(req.headers['x-stub-delay-ms'] || 0))
            } else {
                res.writeHead(200, { 'Content-Type': 'application/json' })
                res.end(JSON.stringify({ stub: name }))
            }
        })
    }).listen(port)
}

serve(8086, 'backend')
serve(9080, 'keycloak')
