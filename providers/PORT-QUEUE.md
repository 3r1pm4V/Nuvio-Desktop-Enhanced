# Priority provider port queue — 2026-12-17

| Requested source | Technical lead | Review status |
|---|---|---|
| KKPhim | JSON catalog/detail API; title and explicit episode identity | pending verified source license and content authorization |
| NguonC | JSON catalog/detail API; explicit season and episode identity | pending verified source license and content authorization |
| PhimDinhCao | obtain exact Kotlin source and fixtures; do not infer episode order | pending verified source and rights |
| SieuTamPhim | obtain exact Kotlin source and fixtures; preserve episode identity | pending verified source and rights |

No unreviewed provider is registered. The original Sodium/Lunos provider source and license were not retrieved. Publicly reachable API/code is not evidence of rights to distribute or stream its media. Review upstream license, dependencies, authorized media samples, exact metadata and episode fixtures before adding a provider. Do not ship stream extraction/bypass logic for unauthorized media. Existing source registry remains review-only.

0.8.4 adds match-only functionality for compiled-in authorized providers: explicit history provider aliases, exact NFC title/type, unique season/episode with no inferred number, fail-closed ambiguity. Synced v1 rows have no canonical year or external ID, so candidate requires human verification and never resolves a playback URL. Offline tests exercise matching and ambiguity; UI diagnostic lists recent history. Neither provider playback nor cross-provider identity is implemented for these four names.
