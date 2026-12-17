# Experimental browser Gallery

This is a [browser fidelity experiment](https://torph-compose.c5inco.dev/). Android and Desktop remain the supported targets. HTML owns the gallery, controls and edit dialog. Compose Wasm renders `TextMorph` using the shared plugin catalogue, preview sizing and timing. The editor changes the two endpoints and duration only. The Kotlin snippet shows the original preset, not the edits.

From the repository root, with the same JDK and Android SDK as Desktop:

```sh
atc exec gradle tasks :torph-core:wasmJsNodeTest :web-demo:wasmJsBrowserTest :web-demo:wasmJsBrowserDistribution --property experimentalWasm=true --brief
```

The browser tests run the numeric plugins in headless Chrome. Serve `web-demo/build/dist/wasmJs/productionExecutable` over HTTP with `application/wasm` for `.wasm` files. Use a browser with Wasm GC, WebGL and `Intl.Segmenter`. Keep the fonts and their license files together. Skia may fetch additional fallback fonts from `fonts.gstatic.com` for custom text.

## Deploying the test gallery

From the repository root, build the public assets, then deploy them with Wrangler signed in to the Cloudflare account that manages `c5inco.dev`:

```sh
atc exec gradle tasks :web-demo:workerAssets --property experimentalWasm=true --brief
npx wrangler deploy --config web-demo/wrangler.jsonc
```

The `torph-compose` Worker serves `torph-compose.c5inco.dev` directly. Cloudflare manages DNS and HTTPS for the Worker custom domain. No Pages CNAME or zone route is required.

## Driving previews from JavaScript

Once Replay all is enabled, try `window.torph.play('odometer', '$9', '$100', 700)` or `window.torph.play('wave', 'Sun', 'Moon', 450)`. The call returns false before connection or for unknown IDs, empty strings, strings longer than 240 UTF-16 units or durations outside 50–5000 integer milliseconds. Offscreen edits appear settled on scroll. Reloading resets the gallery.

The static article IDs and fallback text mirror the shared presets. Keep them in sync when changing the catalogue. One bundle supplies all previews. `ComposeViewport` has no disposal handle, so the page keeps up to ten hosts in an LRU pool and recycles the oldest offscreen slot only on demand (coalesced in `requestAnimationFrame` during fast scroll). Do not mount all 30 at once: Chrome and WebKit both lost 14 contexts in the spike. If the Wasm download fails or a WebGL context is lost, the gallery shows static previews until reload.

`web-demo/build.gradle.kts` wires Kotlin/Wasm directly to Skiko's exported Wasm functions (`awaitSkiko` + `wasmExports`, per CMP-11094 / CMP-10986) and also wraps `skiko.mjs` JS forwarders in `try { return ... } finally {}` before webpack to work around the Safari / WebKit 27.2 JS-to-Wasm tail-call float bug (CMP-10986, SKIKO-1230, WebKit #79391, matching JetBrains/skiko#1371), verifying the production bundle retains both. Remove the `skiko.mjs` `try/finally` workaround once Skiko ships the fix and iOS/macOS 27.2 traffic no longer needs it.

## What the flag changes

The flag adds Wasm targets, the browser entry point and Kotlin's tool distribution repositories. Maven publication fails while the flag is on. Without it, `torph-core` still supplies the JVM jar and `torph-core-kmp` holds Kotlin metadata. The API continues to use `java.util.Locale` on Android and Desktop.

Common code owns segmentation policy, matching, motion and plugin behavior. JVM code retains the JDK Unicode operations, ICU adapters and thread-safe caches. Desktop and Wasm share Skia drawing and cluster geometry. Browser code uses `Intl` for boundaries and number formatting (at most 100 fraction digits), and observes `prefers-reduced-motion`.

## Manual checks before considering a website

1. Compare all five groups at 1080 × 760 with Desktop. Replay at both speeds and check the word and odometer tiles during motion. Check wrapping at 390 × 844.
2. Edit the odometer, replay, scroll through the catalogue and return. Check that the edited value survives, Escape restores focus to the opener and the accessibility tree shows the gallery again.
3. Toggle reduced motion while the page is open. Replay and speed controls should disappear. Block a bundled font and reload to verify the error message.
4. Test real mobile browsers, non-Latin text with fallback downloads blocked, and cold loads over a limited connection. The Node tests cover core logic only. The default CI workflow does not exercise the browser.
