import { createHash } from "node:crypto"
import { existsSync, readdirSync, readFileSync } from "node:fs"
import { resolve } from "node:path"
import type { Plugin } from "vite"

const ID = "virtual:downloads"

/**
 * Exposes the files that really exist in `public/downloads`, with their size
 * and SHA-256, so the site can't link to a download that isn't there.
 */
export function downloads(): Plugin {
  let dir = ""
  return {
    name: "tellora-downloads",
    configResolved(config) {
      dir = resolve(config.publicDir, "downloads")
    },
    resolveId: (id) => (id === ID ? `\0${ID}` : undefined),
    load(id) {
      if (id !== `\0${ID}`) return
      const names = existsSync(dir)
        ? readdirSync(dir).filter((name) => /\.(zip|apk)$/.test(name))
        : []
      const files = Object.fromEntries(
        names.map((name) => {
          const data = readFileSync(resolve(dir, name))
          const sha256 = createHash("sha256").update(data).digest("hex")
          return [name, { size: data.byteLength, sha256 }]
        })
      )
      return `export default ${JSON.stringify(files)}`
    },
  }
}
