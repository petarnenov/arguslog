// Runtime config for the Arguslog dashboard. Loaded BEFORE the main bundle so env.ts can
// read window.__ARGUSLOG_CONFIG__ at import time.
//
// The Helm chart mounts its own runtime-config.js over this file, so changing a Keycloak URL
// needs no rebuild.
//
// The empty defaults below apply wherever nothing replaces the file (`vite dev`, a plain
// `docker run` of the image): env.ts falls through to the VITE_* build-time values, which
// themselves fall back to localhost defaults.
//
// Empty strings are intentionally treated as "unset" by env.ts so a missing value
// doesn't mask the dev-time defaults.
window.__ARGUSLOG_CONFIG__ = {};
