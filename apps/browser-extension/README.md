# Arguslog MCP Console extension

Chromium-first MV3 browser extension built with WXT. It connects to the local MCP server at `http://localhost:8090/mcp`, stores the Arguslog PAT encrypted in the background service worker, and exposes curated operator surfaces for workspace, issues, releases, workflows, playbooks, and advanced MCP tool execution.

## Scripts

- `pnpm dev` — WXT development mode
- `pnpm build` — production build into `.output/chrome-mv3`
- `pnpm test` — unit tests
- `pnpm typecheck` — strict TypeScript validation

## Load in Chrome

1. Run `pnpm build`
2. Open `chrome://extensions`
3. Enable **Developer mode**
4. Click **Load unpacked**
5. Select `.output/chrome-mv3`

## Addresses

The manifest grants host access to the local MCP server (`http://localhost:8090`) and the local dashboard (`http://localhost:5173`). Both are defined in `src/shared/constants/local-addresses.ts`.

The endpoint can be changed in Settings. An endpoint on another origin must allow the extension through CORS, and page-context detection stays limited to the local dashboard.

## Telemetry

The extension reports its own errors only when it is built with `VITE_DOGFOOD_DSN` set to a DSN of your instance. Without the variable the SDK is not initialised.

## Important paths

- `src/entrypoints/background.ts` — stateless MCP broker, auth, diagnostics, typed message handling
- `src/entrypoints/sidepanel/*` — primary React workspace UI
- `src/entrypoints/popup/*` — quick status surface
- `src/entrypoints/options/*` — settings and diagnostics export
- `src/entrypoints/arguslog.content.ts` — page-context detection on the local dashboard
- `src/shared/domain/*` — UI-facing services over the background message bus
