# RAWbt Scalability and Reliability Plan

Scope: RAWbt only. Do not modify or depend on other AppDIGI applications.

## Architecture requirements

- Keep document editing, PDF/image rendering, ESC/POS generation, and printer I/O on the user's device.
- Keep the hosted application static and cacheable through Cloudflare Pages/CDN. Do not introduce a per-user server rendering or printing dependency.
- Keep version metadata and release artifacts static. Version checks must be non-blocking, time-bounded, and fail open when offline.
- Do not add paid APIs, paid queues, analytics, or mandatory accounts.

## Reliability work before mass rollout

1. Bound all asynchronous work. Use a single serialized print queue per connected printer; reject or queue duplicate submissions explicitly.
2. Avoid unbounded threads and large in-memory Base64 copies for shared files. Stream/copy with explicit size limits and clear lifecycle handling.
3. Close PDF renderers, pages, file descriptors, Bluetooth GATT connections, and callbacks in finally/cancellation paths.
4. Make BLE writes respect characteristic write mode and callback/acknowledgement behavior; handle disconnects, timeouts, retries, and cancellation without silently duplicating print data.
5. Version static asset caches and use safe cache fallback for offline use. Never cache cross-origin responses or user document data.
6. Preserve applicationId, signing identity, app data, and user preferences across native updates.
7. Add release checks for APK signature consistency, monotonically increasing versionCode, artifact checksum, and successful Android build.

## Load and device test plan

### Static delivery/load tests
- Exercise 1,000, 5,000, and 10,000 concurrent page and version-manifest requests against the deployed CDN using a controlled load test.
- Record p50/p95/p99 latency, HTTP error rate, cache hit ratio, and origin requests.
- Confirm no dynamic per-user backend is required for normal app use or printing.

### Android device tests
- Test supported Android versions from API 26 through the current target SDK.
- Test low-memory devices, app background/foreground transitions, rotation, offline startup, and interrupted downloads.
- Test BLE scan, connect, disconnect, reconnect, small/large print jobs, cancellation, and printer power loss.
- Test update installation over an existing installation and verify settings/data retention.

## Release gates

- No known P0/P1 crash, data-loss, duplicate-print, or update-signature issue.
- Android debug and signed release builds succeed.
- Update package has the same applicationId and signing certificate as the installed release.
- Load test results are recorded; no capacity claim is made until measured.
- Existing print flows pass regression tests before merging to main.

## Important limitations

A CDN can distribute static files to large audiences, but real capacity and latency depend on cache behavior, geography, device/network quality, and provider limits. Concurrent user count alone does not prove printer reliability. Printing remains constrained by each device, OS, Bluetooth stack, and printer hardware.
