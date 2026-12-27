// Runtime config for the Arguslog landing. Loaded before the main bundle so env.ts can read
// window.__ARGUSLOG_CONFIG__ at import time. A deployment mounts its own copy over this file;
// the empty default keeps the VITE_* build-time values.
window.__ARGUSLOG_CONFIG__ = {};
