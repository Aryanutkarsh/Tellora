/**
 * Everything that changes with a release lives here.
 *
 * Downloads link to the GitHub release (`url`). Without a `url`, files are read
 * from `public/downloads/` (run `npm run downloads` to
 * copy them from `../dist`). To host one elsewhere, set its `url`. A download
 * with neither a file nor a `url` is shown as unavailable, never as a dead link.
 */
export type DownloadTarget = {
  version: string
  file: string
  url?: string
  /** For a file hosted at `url`: its size in bytes and SHA-256, shown on the page. */
  bytes?: number
  sha256?: string
}

const release =
  "https://github.com/shashankchaurasia136/Tellora/releases/download/v2.1.12"

export const site = {
  name: "Tellora",
  tagline: "Your phone, on your Mac. No cloud. No internet needed.",
  github: "https://github.com/shashankchaurasia136/Tellora",
  /** Shown on the author card near the end of the page. */
  author: {
    name: "Shashank Chaurasia",
    github: "https://github.com/shashankchaurasia136",
  },
  downloads: {
    mac: {
      version: "2.1.10",
      file: "Tellora-2.1.10-macOS.zip",
      url: `${release}/Tellora-2.1.10-macOS.zip`,
      bytes: 11136164,
      sha256:
        "5ab5a9be5947624bda9c30dc4b266b97cfc895ff29967b284b4953bc89d440c2",
    },
    android: {
      version: "2.1.12",
      file: "Tellora-2.1.12-Android.apk",
      url: `${release}/Tellora-2.1.12-Android.apk`,
      bytes: 2728705,
      sha256:
        "33bc2fcaa13d615ffbe3c3c1452df2091fed4b8c024e563a64d62a14b592de46",
    },
  } satisfies Record<string, DownloadTarget>,
}

export type Platform = keyof typeof site.downloads
