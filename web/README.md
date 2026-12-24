# Tellora website

React, Vite, TypeScript, Tailwind CSS and shadcn/ui (Base UI), with a few
[React Bits](https://reactbits.dev) components and GSAP for motion.

```sh
npm install
npm run downloads   # copy the release files from ../dist into public/downloads
npm run dev         # http://localhost:5173
npm run build       # typecheck and build into dist/
```

## Releasing a new version

1. Update the versions and file names in `src/site.config.ts`.
2. Run `npm run downloads`, then `npm run build`.

The build reads each file's size and SHA-256. A download whose file is missing
shows "Download not available yet" instead of a broken link. The files are
git-ignored, so a host that builds from git needs a `url` for each download in
`src/site.config.ts` (GitHub Releases, for example).

## Layout

| Folder                     | What's in it                                                               |
| -------------------------- | -------------------------------------------------------------------------- |
| `src/components/sections/` | The page, one file per section                                             |
| `src/components/demo/`     | The interactive Tellora window and its seven screens                       |
| `src/components/buddies/`  | The two characters, and the things they throw to each other                |
| `src/components/mockups/`  | Small pieces of app UI                                                     |
| `src/components/site/`     | Shared layout, buttons and logo                                            |
| `src/components/ui/`       | shadcn/ui components                                                       |
| `src/components/*.tsx`     | React Bits components, kept as published                                   |
| `src/content/`             | FAQ text                                                                   |
| `design/`                  | SVG sources of `public/icon.png` (256 px) and `public/favicon.png` (64 px) |

## Look and motion

- The phone is always mint and the Mac is always yellow. Sections sit on flat
  colour panels: pass a `tone` to `Section`, or use a `tone-*` class. App
  mockups go inside `app-ui`, which keeps the apps' own dark look.
- Faces follow the pointer through `src/lib/gaze.ts`.
- Looping animations pause off screen (`data-play`). An element's resting style
  is its finished state, which is what "reduce motion" shows.
