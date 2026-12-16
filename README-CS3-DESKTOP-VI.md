# Nuvio Desktop Enhanced CS3 v0.3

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

## Phạm vi
Chưa tích hợp tìm kiếm/phát qua CS3 bên ngoài lab. Cần chọn provider hợp pháp có mã nguồn, xác minh giấy phép và chuyển sang API adapter JVM. Nuvio JavaScript plugin hiện tại vẫn dùng hệ thống cũ. Auto-refresh metadata chỉ chạy khi mở Settings, không có dịch vụ update nền. Không truyền URL chứa credentials/token vào repo catalog. Không khẳng định runtime/cài đè/kết nối backend nếu chưa test thiết bị.
