# Nuvio Desktop Enhanced CS3 v0.4

Nhánh phát triển Windows x64 từ NuvioDesktop GPL-3.0 và catalog foundation v0.1. Giữ nguyên LICENSE/notice.

## Tính năng
- Settings > Plugins: mục CloudStream (CS3) riêng, nhập link HTTPS repo.json hoặc link chuyển hướng, xem số lượng plugin, tên/logo/author/language/version/status/hash metadata.
- Lưu metadata cục bộ theo account/profile; refresh thủ công hoặc check khi mở Settings nếu lần check thành công cách đây >= 24 giờ. Lỗi mạng giữ dữ liệu cũ; lọc plugin và xem thêm theo nhóm 25. Không tự tải .cs3; chưa thực thi Android DEX.
- Tách Windows MSI tên NuvioEnhanced, upgrade UUID riêng, thư mục app data/cache chính NuvioEnhanced và native WebView2/cache, shortcut/restart riêng. v0.2 là lần đầu có định danh riêng: dữ liệu bản Desktop chính thức/v0.1 không được tự migrate. Chưa xác minh cài song song thực tế, các deep-link/third-party settings vẫn cần kiểm tra.
- CI test catalog + đóng gói MSI Windows. Cấu hình backend công khai được phép: NUVIO_SUPABASE_URL và NUVIO_SUPABASE_ANON_KEY dưới dạng repository secrets; không dùng service-role key. Nếu chưa cấu hình thì login chưa được kiểm chứng.

## v0.3 — JVM runtime lab

- Settings > Plugins > CloudStream (CS3) > JVM runtime lab > Open diagnostic.
- Search fixture (gõ Desktop), chọn Desktop Runtime Demo, chọn Resolve Episode 1/2/3. Dữ liệu kiểm thử cố ý đảo thứ tự; runtime giữ nguyên payload khi sắp xếp tập.
- Provider Kotlin biên dịch cùng ứng dụng, registry tĩnh, thao tác IO ngoài UI thread, tối đa 2 thao tác đang chạy, timeout hợp tác 10 giây, truyền cancellation, lỗi không lộ payload.
- Chỉ trả descriptor HTTPS hợp lệ, loại URL có userinfo/file scheme; không fetch hay gửi URL vào player. Domain example.invalid là fixture offline, không thể phát. Bộ lọc URL không phải chính sách bảo mật mạng/SSRF.
- Unit test: giữ ID tập khi sắp xếp, từ chối tập không thuộc metadata/provider lạ/URL không hợp lệ, timeout và cancellation. Không tải JAR/DEX/CS3 từ mạng.
- Đây là API adapter nguồn JVM thử nghiệm, chưa tương thích SDK CloudStream Android, không phải sandbox. Các provider từ repo vẫn chỉ có metadata; v0.4 cần adapter được phép, kiểm thử phát và tích hợp tìm kiếm.

## v0.4 — Playback + tiếp tục xem (gộp 0.4/0.5)
- Settings > Plugins > CloudStream > JVM runtime lab & open media: search Big Buck Bunny, chọn kết quả, Play / Resume hoặc Play from beginning. Search Desktop vẫn kiểm thử 3 tập offline.
- Provider Kotlin JVM biên dịch sẵn, tìm kiếm song song có giới hạn và timeout theo provider. Không chạy plugin Android từ repo.
- Big Buck Bunny © 2008 Blender Foundation, CC BY 3.0: https://peach.blender.org/about/ . W3C test media: https://www.w3.org/2010/05/video/mediaevents . Stream MP4 HTTPS theo danh mục cố định; không nhúng video vào MSI. Phát qua player Nuvio hiện có, giữ nguyên credit của nguồn. Kết nối phát thực tế chưa kiểm chứng.
- Dùng WatchProgressRepository hiện có và ID ổn định cs3open:blender:big-buck-bunny:2008, profile hiện hành; resume theo ID chính xác, mở lại từ Continue Watching, phát lại từ đầu nếu muốn. Không tạo backend hoặc ghi trực tiếp bảng mới. Đồng bộ phụ thuộc backend/nguồn progress đã cấu hình, chưa kiểm thử Android ↔ Windows (Android fork chưa có adapter cùng ID).
- Test JVM: kết quả search/resolve, chặn URL ngoài allowlist, resume/restart/ID sai/completed. Cần test seek, lỗi mạng, đóng/mở app, đổi profile, sync, và source headers/subtitles với provider được cấp phép khác. Chưa thay đổi cơ chế EOF/seek native vì chưa tái hiện lỗi Windows.
- Bản này chỉ có open-media provider mẫu và fixture; không tích hợp provider CS3 bên ngoài hay search toàn ứng dụng.

## Phạm vi
Chưa tích hợp tìm kiếm/phát provider CS3 bên ngoài catalog/lab. Cần chọn provider hợp pháp có mã nguồn, xác minh giấy phép và chuyển sang API adapter JVM. Nuvio JavaScript plugin hiện tại vẫn dùng hệ thống cũ. Auto-refresh metadata chỉ chạy khi mở Settings, không có dịch vụ update nền. Không truyền URL chứa credentials/token vào repo catalog. Không khẳng định runtime/cài đè/kết nối backend nếu chưa test thiết bị.

## v0.7 — Source-level JVM provider port foundation
- Lớp `PortedMainApi` và `DesktopCs3PortAdapter` ánh xạ search/load/loadLinks callback sang runtime hiện tại, bảo toàn opaque episode data, headers và subtitles; từ chối duplicate episode payload. Provider open media chuyển sang adapter, giữ nguyên ID và descriptor.
- Thêm test fixture source port và regression Big Buck Bunny; chưa tương thích binary CloudStream .cs3/Android SDK, chưa port external providers.
- `providers/sources.json` theo dõi SDK CloudStream GPL-3.0 tại pin đã xác minh, chưa có provider bên ngoài được review. Workflow read-only phát hiện ref thay đổi, upload báo cáo; không tự clone/execute/update pin/phát hành. Schedule chỉ hoạt động khi workflow có trên default branch. Push source đã duyệt vào nhánh phát triển kích hoạt MSI CI.


## v0.8.7 — Player handoff diagnostic
- User confirmed v0.8.5 Big Buck Bunny opens and plays, while a ported source Play button leaves Settings visible. Root cause not yet reproduced.
- Queue ported playback in the root composition, prevent duplicate launches, and show explicit missing-launch/navigation messages and a player-entered toast. Unit test checks the request-to-launch mapping using a synthetic source. No source extraction or authentication changes; test with authorized media on Windows after CI.


## v0.8.8 — CS3 search and episode/source picker
- 0.8.7 user reported search result text hard to see, selecting episode 23 seemed unresponsive. Code appended sources and errors below all episodes in the same scrolling list. New separate episode/source states reset scroll and show loading/error/retry, selected episode and source buttons immediately; poster cards with provider/year and explicit theme colors. Settings diagnostic uses same picker. Open-media handoff diagnostic uses the licensed Big Buck Bunny source via ported callback, distinct from existing open-media path. No provider extraction changes; actual playback is not verified.
