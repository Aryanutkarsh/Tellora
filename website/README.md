# Website

A static site: `index.html`, `style.css`, `main.js`, `site.config.js` and `assets/`.
No build step and no dependencies. It works on any static host (GitHub Pages,
Netlify, Vercel, Cloudflare Pages) or opened locally.

## Preview

    cd website && python3 -m http.server 8090
    # then open http://localhost:8090

## Renaming the app

Change `name` in `site.config.js`. It fills in the nav, headings, buttons,
the demo window, the footer and the tab title. Also replace `assets/icon.png`,
and the fallback text inside `<title>` and the `data-name` tags in
`index.html` (shown only if JavaScript is off).

## Downloads

The buttons point at `downloads/Tellora-macOS.zip` and
`downloads/Tellora-Android.apk` (set in `site.config.js`). Copy new builds
from `dist/` there, or point the config at GitHub Releases. The binaries are
git-ignored.
