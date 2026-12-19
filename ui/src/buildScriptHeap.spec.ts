// The UI build sets its own V8 heap ceiling (task FDAW-392): since main #997 (elkjs) `vite build` needs more than
// node's default heap on a seat with a small memory limit. CI builds at its own larger default and stays green if the
// flag is dropped, so this pin is the only check that notices.
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

describe('ui/package.json scripts.build', () => {
    it('runs vite through node with --max-old-space-size of at least 4096', () => {
        const build: string = JSON.parse(readFileSync(resolve(__dirname, '../package.json'), 'utf8')).scripts.build
        const m = /^node --max-old-space-size=(\d+) node_modules\/vite\/bin\/vite\.js build$/.exec(build)
        expect(m, build).not.toBeNull()
        expect(Number(m![1])).toBeGreaterThanOrEqual(4096)
    })
})
