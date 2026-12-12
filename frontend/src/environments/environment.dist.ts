/**
 * API base URL — standalone hub distribution (Gradle task `distHub`).
 * The hub serves the UI under /prjxp/ and its REST API under /api/ on the same
 * origin, so no reverse-proxy prefix is needed.
 */
export const API_BASE = '/api';
