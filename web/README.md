# Tellora website

React, Vite, TypeScript, Tailwind CSS and shadcn/ui (Base UI), with a few
[React Bits](https://reactbits.dev) components for motion.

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

| Folder | What's in it |
|---|---|
| `src/components/sections/` | The page, one file per section |
| `src/components/demo/` | The interactive Tellora window and its seven screens |
| `src/components/mockups/` | Device frames and small pieces of app UI |
| `src/components/site/` | Shared layout, buttons and logo |
| `src/components/ui/` | shadcn/ui components |
| `src/components/*.tsx` | React Bits components, kept as published |
| `src/content/` | FAQ text |
