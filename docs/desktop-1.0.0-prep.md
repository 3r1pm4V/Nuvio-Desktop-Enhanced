# Windows 1.0.0 preparation — 2026-12-18

Baseline: Desktop 0.9.0 `cf03cd0ee91837ab4f1cc655a51f856360847601`. Work on this branch only until device feedback. The standard Windows packaging workflow remains triggered on feature/desktop-cs3-foundation, so this draft branch does not start another MSI build automatically.

## Implemented in preparation
- Display-only de-duplication of remote CS3 cards when provider, title, type, exact artwork and explicit episode agree. Keep newest timestamp, including completion. Different providers and uncertain matches stay visible. No database mutation.
- Explicit search refresh bypasses catalog cache and retries a fresh request. Retry history candidate lookup; improve dialog contrast.
- Regression tests for duplicate history and catalog refresh. CI/device validation still pending.

## Next after 0.9.0 device feedback
1. Confirm playback through direct, authorized source adapters (KKPhim/NguonC); separate resolver failures from native player errors using sanitized diagnostics. No embed extraction changes.
2. Verify Android-to-Windows exact episode and saved position, restart, seek, errors and alternate-provider confirmation.
3. Design two-way CS3 progress only for an explicitly confirmed Android history identity: persist scoped binding to exact native playback identity, verify genuine player timestamps/duration and account/profile, compare server timestamp, never upload links or provider payload. Keep current desktop private sync read-only until binding and conflict tests pass. Do not change official backend.
4. Review native ported local duplicate cards, local resume and UI performance using actual feedback; avoid merging titles without corroborating metadata.
5. Run one Windows CI build after review; preserve installation identity, backend secrets, existing data and Android 4.6.0.

No new provider integrations or changes to signing/backend configuration in this preparation.
