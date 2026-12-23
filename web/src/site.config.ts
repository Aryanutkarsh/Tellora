/**
 * Everything that changes with a release lives here.
 *
 * Download files are read from `public/downloads/` (run `npm run downloads` to
 * copy them from `../dist`). To host one elsewhere, set its `url`. A download
 * with neither a file nor a `url` is shown as unavailable, never as a dead link.
 */
export type DownloadTarget = {
  version: string
  file: string
  url?: string
}

export const site = {
  name: "Tellora",
  tagline: "Your phone, on your Mac. No cloud. No internet needed.",
  github: "https://github.com/shashankchaurasia136/Tellora",
  downloads: {
    mac: { version: "2.1.10", file: "Tellora-2.1.10-macOS.zip" },
    android: { version: "2.1.12", file: "Tellora-2.1.12-Android.apk" },
  } satisfies Record<string, DownloadTarget>,
}

export type Platform = keyof typeof site.downloads
