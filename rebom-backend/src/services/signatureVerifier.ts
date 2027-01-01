// Signature verification subprocess wrapper for the verifySignature
// GraphQL mutation. Two formats in v1:
//
//   SSH — ssh-keygen -Y verify, allowed_signers built from enrolled keys
//   GPG — gpg --verify into a transient keyring built from enrolled
//         ASCII-armoured pubkeys
//
// X.509 is not handled here in v1; rearm-backend short-circuits to
// ERRORED before this resolver is reached.
//
// Trust-store assembly happens in rearm-backend; this service is
// stateless w.r.t. enrolled keys — it accepts whatever wire-format
// trust store the caller passes in.

import { promises as fs } from 'fs'
import * as os from 'os'
import * as path from 'path'
import { spawnChild } from '../childProcess'
import { buildChildEnv, ChildTool } from '../childEnv'
import { logger } from '../logger'

export type VerifierVerdict = 'VERIFIED' | 'INVALID_SIGNATURE' | 'UNKNOWN_KEY' | 'KEY_EXPIRED' | 'KEY_REVOKED' | 'ERRORED'

export interface VerifyResult {
  verdict: VerifierVerdict
  matchedFingerprint?: string | null
  details?: string | null
}

export interface VerifyInput {
  format: 'SSH' | 'GPG'
  signatureB64: string
  payloadB64: string
  trustStoreB64: string
  expectedIdentity?: string | null
}

export async function verifySignature (input: VerifyInput): Promise<VerifyResult> {
  switch (input.format) {
    case 'SSH':
      return verifySsh(input)
    case 'GPG':
      return verifyGpg(input)
    default:
      return { verdict: 'ERRORED', details: `Unknown format: ${input.format}` }
  }
}

// ssh-keygen -Y verify -f allowed_signers -I <identity> -n <namespace>
// -s <signature> < <payload>
//
// Reads the signature blob and payload from temp files. Identity in
// the allowed_signers must match the -I we pass — when the caller
// hasn't pinned an identity we sweep the allowed_signers and try
// each principal until one verifies (so a single endpoint serves
// the multi-key org case without the caller having to know which
// key is "the" key).
async function verifySsh (input: VerifyInput): Promise<VerifyResult> {
  const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'verify-ssh-'))
  try {
    const sigPath = path.join(tmpDir, 'signature.sig')
    const payloadPath = path.join(tmpDir, 'payload.bin')
    const allowedPath = path.join(tmpDir, 'allowed_signers')
    await fs.writeFile(sigPath, Buffer.from(input.signatureB64, 'base64'))
    await fs.writeFile(payloadPath, Buffer.from(input.payloadB64, 'base64'))
    await fs.writeFile(allowedPath, Buffer.from(input.trustStoreB64, 'base64'))

    const allowedSignersContent = (await fs.readFile(allowedPath, 'utf8')).trim()
    if (!allowedSignersContent) {
      return { verdict: 'UNKNOWN_KEY', details: 'Empty allowed_signers — no enrolled SSH keys for org' }
    }

    const identitiesToTry: string[] = input.expectedIdentity
      ? [input.expectedIdentity]
      : allowedSignersContent.split('\n')
          .map((l) => l.split(/\s+/)[0])
          .filter((s) => !!s && s !== '*')

    if (identitiesToTry.length === 0) {
      // Allowed_signers had wildcard principals only — ssh-keygen still needs
      // a concrete -I, so synthesize one (the verifier ignores it when the
      // entry uses *).
      identitiesToTry.push('placeholder@reliza')
    }

    let lastErr = 'no identity verified'
    let sawInvalidSignature = false
    for (const identity of identitiesToTry) {
      const res = await runSshKeygenYVerify({
        sigPath,
        payloadPath,
        allowedSignersPath: allowedPath,
        identity,
        namespace: 'git',
      })
      if (res.verdict === 'VERIFIED') {
        return res
      }
      // Parse failures / subprocess errors are blob-level — they aren't going
      // to change between principals, so don't mask them as UNKNOWN_KEY by
      // continuing the loop. Surface them immediately.
      if (res.verdict === 'ERRORED' || res.verdict === 'INVALID_SIGNATURE') {
        if (res.verdict === 'INVALID_SIGNATURE') {
          sawInvalidSignature = true
        } else {
          return res
        }
      }
      lastErr = res.details ?? lastErr
    }
    return { verdict: sawInvalidSignature ? 'INVALID_SIGNATURE' : 'UNKNOWN_KEY', details: lastErr }
  } catch (e: any) {
    logger.error({ err: e }, 'SSH verifier failed')
    return { verdict: 'ERRORED', details: e?.message ?? String(e) }
  } finally {
    await fs.rm(tmpDir, { recursive: true, force: true }).catch(() => null)
  }
}

interface SshArgs {
  sigPath: string
  payloadPath: string
  allowedSignersPath: string
  identity: string
  namespace: string
}

function runSshKeygenYVerify (args: SshArgs): Promise<VerifyResult> {
  return new Promise((resolve) => {
    const proc = spawnChild('ssh-keygen', [
      '-Y', 'verify',
      '-f', args.allowedSignersPath,
      '-I', args.identity,
      '-n', args.namespace,
      '-s', args.sigPath,
    ], { stdio: ['pipe', 'pipe', 'pipe'], env: buildChildEnv(ChildTool.SSH_KEYGEN) })
    fs.readFile(args.payloadPath).then((buf) => {
      proc.stdin.write(buf)
      proc.stdin.end()
    }).catch((e) => proc.kill())
    let stdout = ''
    let stderr = ''
    proc.stdout.on('data', (chunk) => { stdout += chunk })
    proc.stderr.on('data', (chunk) => { stderr += chunk })
    proc.on('close', async (code) => {
      const combined = `${stdout}\n${stderr}`.trim()
      if (code === 0) {
        // Compute fingerprint of the matching key for the verdict. The
        // -Y verify output names the signer but not the fingerprint —
        // we re-derive by feeding the allowed_signers principal back
        // through `ssh-keygen -lf` against the line.
        const fingerprint = await pickFingerprintForIdentity(args.allowedSignersPath, args.identity)
        resolve({ verdict: 'VERIFIED', matchedFingerprint: fingerprint, details: combined })
        return
      }
      const text = combined.toLowerCase()
      // Parse-level failures: the signature blob itself is malformed, so
      // ssh-keygen never reaches the cryptographic check. Treat as ERRORED
      // (subprocess-level fault) rather than INVALID_SIGNATURE (legitimately
      // bad sig over a good blob).
      if (text.includes("couldn't parse signature")
          || text.includes('cannot parse signature')
          || text.includes('invalid format')
          || text.includes('sshsig_armor')) {
        resolve({ verdict: 'ERRORED', details: combined })
        return
      }
      if (text.includes('signature verification failed') || text.includes('bad signature')) {
        resolve({ verdict: 'INVALID_SIGNATURE', details: combined })
      } else if (text.includes('no principal matched') || text.includes('not authorized') || text.includes('not found in')) {
        resolve({ verdict: 'UNKNOWN_KEY', details: combined })
      } else {
        resolve({ verdict: 'ERRORED', details: combined || `ssh-keygen exited ${code}` })
      }
    })
  })
}

async function pickFingerprintForIdentity (allowedSignersPath: string, identity: string): Promise<string | null> {
  try {
    const text = await fs.readFile(allowedSignersPath, 'utf8')
    const match = text.split('\n').find((l) => {
      const principal = l.split(/\s+/)[0]
      return principal === identity || principal === '*'
    })
    if (!match) return null
    const parts = match.split(/\s+/)
    const keyMaterial = parts.slice(1).join(' ').trim()
    if (!keyMaterial) return null
    return await fingerprintSshKey(keyMaterial)
  } catch (e) {
    return null
  }
}

function fingerprintSshKey (keyLine: string): Promise<string | null> {
  return new Promise(async (resolve) => {
    const tmp = await fs.mkdtemp(path.join(os.tmpdir(), 'sshfp-'))
    const keyPath = path.join(tmp, 'k.pub')
    await fs.writeFile(keyPath, keyLine + '\n')
    const proc = spawnChild('ssh-keygen', ['-lf', keyPath], { env: buildChildEnv(ChildTool.SSH_KEYGEN) })
    let out = ''
    proc.stdout.on('data', (chunk) => { out += chunk })
    proc.on('close', async () => {
      await fs.rm(tmp, { recursive: true, force: true }).catch(() => null)
      const parts = out.trim().split(/\s+/)
      // Output: <bits> SHA256:<fp> <comment> (<type>)
      resolve(parts[1] ?? null)
    })
  })
}

// The start of a status line of gpg (--status-fd); the word after it is the status.
const GPG_STATUS_PREFIX = '[GNUPG:] '

// The status words of gpg that take part in the verdict. All others decide nothing.
enum GpgStatus {
  GOODSIG = 'GOODSIG',
  BADSIG = 'BADSIG',
  EXPSIG = 'EXPSIG',
  EXPKEYSIG = 'EXPKEYSIG',
  REVKEYSIG = 'REVKEYSIG',
  ERRSIG = 'ERRSIG',
  NO_PUBKEY = 'NO_PUBKEY'
}

// gpg writes one of these, or BADSIG, for each signature it checked.
const SIGNATURE_STATUSES: readonly string[] = [
  GpgStatus.GOODSIG, GpgStatus.EXPSIG, GpgStatus.EXPKEYSIG, GpgStatus.REVKEYSIG, GpgStatus.ERRSIG
]

// gpg ends with 2 for a good signature whose armour has no checksum line and no padding.
const GOODSIG_EXIT_CODES: readonly (number | null)[] = [0, 2]

const NOT_ONE_SIGNATURE = 'gpg did not report exactly one signature for this file.'
const SIGNATURE_EXPIRED = 'The signature itself has expired.'

interface GpgOutcome {
  verdict: VerifierVerdict
  matchedFingerprint?: string
  reason?: string
}

// The status lines of gpg, each as its words without the prefix. A line ends at a line feed only.
function gpgStatusLines (stdout: string): string[][] {
  return stdout.split('\n')
    .filter((line) => line.startsWith(GPG_STATUS_PREFIX))
    .map((line) => line.slice(GPG_STATUS_PREFIX.length).split(' '))
}

// The verdict for the status lines and the exit code of gpg --verify: a bad signature comes first,
// then there has to be exactly one signature, and its status decides.
function gpgOutcome (statusLines: string[][], exitCode: number | null): GpgOutcome {
  const words = statusLines.map((line) => line[0])
  if (words.includes(GpgStatus.BADSIG)) {
    return { verdict: 'INVALID_SIGNATURE' }
  }
  const signatures = statusLines.filter((line) => SIGNATURE_STATUSES.includes(line[0]))
  if (signatures.length !== 1) {
    return { verdict: 'ERRORED', reason: NOT_ONE_SIGNATURE }
  }
  const [status, keyId] = signatures[0]
  switch (status) {
    case GpgStatus.ERRSIG:
      return { verdict: words.includes(GpgStatus.NO_PUBKEY) ? 'UNKNOWN_KEY' : 'ERRORED' }
    case GpgStatus.EXPSIG:
      return { verdict: 'INVALID_SIGNATURE', reason: SIGNATURE_EXPIRED }
    case GpgStatus.REVKEYSIG:
      return { verdict: 'KEY_REVOKED' }
    case GpgStatus.EXPKEYSIG:
      return { verdict: 'KEY_EXPIRED' }
    case GpgStatus.GOODSIG:
      return GOODSIG_EXIT_CODES.includes(exitCode)
        ? { verdict: 'VERIFIED', matchedFingerprint: keyId.toUpperCase() }
        : { verdict: 'ERRORED' }
    default:
      return { verdict: 'ERRORED' }
  }
}

// gpg --verify <sig> <payload>, with the trust keyring made from the ASCII-armoured public key
// that the backend sends.
async function verifyGpg (input: VerifyInput): Promise<VerifyResult> {
  const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'verify-gpg-'))
  try {
    const sigPath = path.join(tmpDir, 'signature.sig')
    const payloadPath = path.join(tmpDir, 'payload.bin')
    const keysPath = path.join(tmpDir, 'pubkeys.asc')
    await fs.writeFile(sigPath, Buffer.from(input.signatureB64, 'base64'))
    await fs.writeFile(payloadPath, Buffer.from(input.payloadB64, 'base64'))
    await fs.writeFile(keysPath, Buffer.from(input.trustStoreB64, 'base64'))

    if ((await fs.readFile(keysPath, 'utf8')).trim() === '') {
      return { verdict: 'UNKNOWN_KEY', details: 'Empty GPG keyring — no enrolled GPG keys for org' }
    }

    const gpgHome = path.join(tmpDir, 'gnupg')
    await fs.mkdir(gpgHome, { mode: 0o700 })
    const env = { ...buildChildEnv(ChildTool.GPG), GNUPGHOME: gpgHome }

    // Import enrolled keys. How it ends does not decide; its messages go into the details.
    const imported = await runProc('gpg', ['--batch', '--import', keysPath], env)

    // Verify; the verdict comes from the status lines, which --status-fd puts on standard output.
    const verify = await runProc('gpg', ['--batch', '--status-fd', '1', '--verify', sigPath, payloadPath], env)
    const { verdict, matchedFingerprint, reason } = gpgOutcome(gpgStatusLines(verify.stdout), verify.code)
    const details = [
      reason,
      imported.code === 0 ? undefined : imported.stderr.trim(),
      `${verify.stdout}\n${verify.stderr}`.trim()
    ].filter((part) => !!part).join('\n')
    return { verdict, matchedFingerprint, details }
  } catch (e: any) {
    logger.error({ err: e }, 'GPG verifier failed')
    return { verdict: 'ERRORED', details: e?.message ?? String(e) }
  } finally {
    await fs.rm(tmpDir, { recursive: true, force: true }).catch(() => null)
  }
}

function runProc (cmd: string, args: string[], env: NodeJS.ProcessEnv): Promise<{ stdout: string, stderr: string, code: number | null }> {
  return new Promise((resolve) => {
    const proc = spawnChild(cmd, args, { env })
    let stdout = ''
    let stderr = ''
    proc.stdout.on('data', (chunk) => { stdout += chunk })
    proc.stderr.on('data', (chunk) => { stderr += chunk })
    proc.on('close', (code) => resolve({ stdout, stderr, code }))
  })
}
