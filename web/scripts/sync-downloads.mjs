// Copies the release files named in src/site.config.ts from ../dist into
// public/downloads, and removes older Tellora builds from there.
import { constants } from "node:fs"
import { access, copyFile, mkdir, readdir, rm } from "node:fs/promises"
import { resolve } from "node:path"
import { site } from "../src/site.config.ts"

const from = resolve(import.meta.dirname, "../../dist")
const to = resolve(import.meta.dirname, "../public/downloads")
const wanted = Object.values(site.downloads).map((d) => d.file)

await mkdir(to, { recursive: true })
for (const name of await readdir(to)) {
  if (/^Tellora-.*\.(zip|apk)$/.test(name) && !wanted.includes(name)) {
    await rm(resolve(to, name))
    console.log(`removed  ${name}`)
  }
}

let missing = 0
for (const name of wanted) {
  try {
    await access(resolve(from, name))
  } catch {
    missing++
    console.warn(`missing  ${name} (not in ${from})`)
    continue
  }
  await copyFile(
    resolve(from, name),
    resolve(to, name),
    constants.COPYFILE_FICLONE
  )
  console.log(`copied   ${name}`)
}
process.exitCode = missing ? 1 : 0
