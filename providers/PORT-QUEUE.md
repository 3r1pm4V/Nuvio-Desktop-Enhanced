# Priority provider port queue — 2026-12-17

| Requested source | Technical lead | Review status |
|---|---|---|
| KKPhim | JSON catalog/detail API (`phimapi.com`); direct HTTPS `link_m3u8` | ported to `KkPhimPortSource` (`kkphim`), offline tests added; pending CI compile/test and runtime verification |
| NguonC | JSON catalog/detail API (`phim.nguonc.com`); direct HTTPS `m3u8` when present | ported to `NguonCPortSource` (`nguonc`), offline tests added; embed-only items fail closed (Cloudflare-gated `streamc.xyz`); pending CI compile/test |
| PhimDinhCao | `1phim22.com` redirects to `phimlongtieng.link` (HTML unreachable/no public JSON API verified) | blocked: no reachable Kotlin source or verified API |
| SieuTamPhim | `sieutamphim.fun` timed out; `Haovnlon/cloudstream-sieutamphim` contains `.cs3` binary only | blocked: no reachable Kotlin source or verified API |

No unreviewed provider is registered. The original Sodium/Lunos provider source and license were not retrieved. Publicly reachable API/code is not evidence of rights to distribute or stream its media. Review upstream license, dependencies, authorized media samples, exact metadata and episode fixtures before adding a provider. Do not ship stream extraction/bypass logic for unauthorized media. Existing source registry remains review-only.

0.8.4 adds match-only functionality for compiled-in authorized providers: explicit history provider aliases, exact NFC title/type, unique season/episode with no inferred number, fail-closed ambiguity. Synced v1 rows have no canonical year or external ID, so candidate requires human verification and never resolves a playback URL. Offline tests exercise matching and ambiguity; UI diagnostic lists recent history. Neither provider playback nor cross-provider identity is implemented for these four names.


## 18/12/2026 — owner-provided JVM archives, static inventory only

15 distinct JARs (16 files including identical NguonC copy). All contain Android references; no dynamic loading, execution or redistribution of archive files. Evidence is class names and static constant/field markers, not live API or content authorization.

| Source | Static evidence / decision |
|---|---|
| KKPhim | JSON/direct field, existing adapter works; unchanged |
| NguonC | DTOs: category lists, episode items with name/slug/m3u8/embed, totalEpisodes; additional Android-dependent playback classes; improved catalog and safe direct-source diagnostics in 1.1.0 |
| VSMOV, ViCDN, RoPhimSoy, KhoPhim, PhimNgan | JSON/API markers and direct field markers; not proof of public documented playback API. Queue for review with source and authorized fixtures |
| Onflix, PhimDinhCao, CLBPhimXua, Yanhh3d | HTML/JSON markers or playback classes; defer until documented interface and authorized media |
| NetShort, Xem20 | Auth-related markers; require official integration and user authorization, no credential extraction |
| 1DPI, 1Sync | Android utilities; do not port (existing sync remains unchanged) |

No new live media endpoint or provider registered. API identifiers in compiled archives are not evidence of access rights. Keep player engine, provider selection, signing, Android and backend unchanged.
