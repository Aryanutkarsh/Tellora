import files from "virtual:downloads"
import { site, type DownloadTarget, type Platform } from "@/site.config"

export type Download = {
  version: string
  file: string
  /** Undefined when there is no verified file or URL to link to. */
  href?: string
  size?: string
  sha256?: string
}

export function getDownload(platform: Platform): Download {
  const target: DownloadTarget = site.downloads[platform]
  const local = files[target.file]
  return {
    version: target.version,
    file: target.file,
    href:
      target.url ??
      (local
        ? `${import.meta.env.BASE_URL}downloads/${target.file}`
        : undefined),
    size:
      (local?.size ?? target.bytes) !== undefined
        ? `${((local?.size ?? target.bytes)! / 1e6).toFixed(1)} MB`
        : undefined,
    sha256: local?.sha256 ?? target.sha256,
  }
}
