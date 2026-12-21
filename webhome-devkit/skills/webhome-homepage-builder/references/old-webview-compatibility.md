# Old WebView Compatibility

Target Android WebView Chromium 50–70 (`minSdk 24`): one parse-time JS error white-screens the whole single-file page. Run `python3 scripts/check_webhome_compat.py <file>` to enforce syntax, forbidden CSS selectors, safe-area addition, ES5 first-script checks, and API/CSS fallback warnings; this reference covers only what the scanner does not catch.

## Required Bootstrap & Third-Party Bundles

- Place the ES5-only bootstrap (`assets/demo/nostr.html` lines 8–214) before main styles and business JS so it sets `fm-native`, polyfills small DOM/ES gaps, and feature-detects `no-layout-gap`, `no-css-functions`, and `no-aspect-ratio` via rendered test elements (not only `CSS.supports`, which can lie on old WebViews).
- Lock third-party library versions and verify their distributed bundle syntax before upgrading.

## Checks Beyond `check_webhome_compat.py`

- **JS syntax not regex-checked:** class fields / `#private` (assign in constructor), regex dotAll `s` flag (use `[\s\S]`), and trailing commas in function parameter lists (Chromium 58 risk).
- **Runtime API guards:** `navigator.clipboard` -> fallback to `document.execCommand("copy")`; `IntersectionObserver` -> guard with `"IntersectionObserver" in window` + passive scroll fallback; `scrollIntoView({ ... })` -> wrap in `try/catch` (old WebViews may coerce object options to boolean).
- **CSS selector list trap:** never combine a modern selector in a comma list with safe selectors—one unsupported selector invalidates the entire rule.
- **Device checks:** confirm zero `SyntaxError`/render crashes in App debug logs (desktop Chrome is insufficient), and long-press TV directional keys across tabs, grids, detail sheets, PanSou results, and settings fields.
