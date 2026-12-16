# Nuvio Desktop Enhanced CS3 v0.2

Nhánh phát triển Windows x64 từ NuvioDesktop GPL-3.0 và catalog foundation v0.1. Giữ nguyên LICENSE/notice.

## Tính năng
- Settings > Plugins: mục CloudStream (CS3) riêng, nhập link HTTPS repo.json hoặc link chuyển hướng, xem số lượng plugin, tên/logo/author/language/version/status/hash metadata.
- Lưu metadata cục bộ theo account/profile; refresh thủ công hoặc check khi mở Settings nếu lần check thành công cách đây >= 24 giờ. Lỗi mạng giữ dữ liệu cũ; lọc plugin và xem thêm theo nhóm 25. Không tự tải .cs3; chưa thực thi Android DEX.
- Tách Windows MSI tên NuvioEnhanced, upgrade UUID riêng, thư mục app data/cache chính NuvioEnhanced và native WebView2/cache, shortcut/restart riêng. v0.2 là lần đầu có định danh riêng: dữ liệu bản Desktop chính thức/v0.1 không được tự migrate. Chưa xác minh cài song song thực tế, các deep-link/third-party settings vẫn cần kiểm tra.
- CI test catalog + đóng gói MSI Windows. Cấu hình backend công khai được phép: NUVIO_SUPABASE_URL và NUVIO_SUPABASE_ANON_KEY dưới dạng repository secrets; không dùng service-role key. Nếu chưa cấu hình thì login chưa được kiểm chứng.

## Phạm vi
Không tích hợp tìm kiếm/phát qua CS3 ở giai đoạn này. Cần chọn provider hợp pháp có mã nguồn và PoC runtime/adapter JVM độc lập trước. Nuvio JavaScript plugin hiện tại vẫn dùng hệ thống cũ. Auto-refresh metadata chỉ chạy khi mở Settings, không có dịch vụ update nền. Không truyền URL chứa credentials/token vào repo catalog. Không khẳng định runtime/cài đè/kết nối backend nếu chưa test thiết bị.
