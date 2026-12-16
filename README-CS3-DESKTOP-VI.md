# Nuvio Desktop Enhanced — CS3 foundation 0.1

Base: NuvioMedia/NuvioDesktop, nhánh Dev, GPL-3.0. Patch này là phần bổ sung,
không phải toàn bộ source Desktop. Chỉ áp dụng vào fork Desktop, không áp vào
repo Android. Giữ nguyên LICENSE và thông tin upstream khi phân phối.

## Đã chuẩn bị
- Core đọc repo.json, plugins.json, metadata, SHA-256, kiểm tra cấu trúc archive
  và chuẩn hoá tập phim, chuyển từ Mobile Enhanced.
- Catalog chỉ đọc metadata, theo redirect HTTPS, giải URL tương đối theo URL
  cuối, giới hạn kích thước phản hồi. Không tải hay chạy DEX.
- Các bài test metadata, redirect, thứ tự tập, kiểm tra archive.
- CI Windows x64: JDK25, Git LFS, WebView2 SDK, desktopTest và đóng gói MSI.
- Không chứa token hay backend credentials. Biến NUVIO_SUPABASE_URL và
  NUVIO_SUPABASE_ANON_KEY chỉ được nhập dưới dạng GitHub secrets của fork
  nếu được phép sử dụng backend đó. Không dùng service-role key.

## Cách áp dụng
Fork https://github.com/NuvioMedia/NuvioDesktop, tên Nuvio-Desktop-Enhanced.
Tạo nhánh feature/desktop-cs3-foundation từ Dev; giải nén các tệp ở cùng
thư mục gốc của fork; không xóa hay thay thế các tệp upstream. Commit/push
nhánh mới, vào Actions xem workflow Enhanced Desktop - Windows x64.

## Giới hạn
Chưa liên kết catalog với giao diện Settings/Search/Player; chưa có runtime
JVM CS3; chưa kiểm chứng build hoặc chạy MSI. Bản MSI nền có thể dùng cùng
định danh nâng cấp với bản Desktop gốc, vì chưa tách package identity;
không dùng thử trên cài đặt chính khi chưa sao lưu dữ liệu.
Nếu chưa cấu hình backend được cấp phép thì không dùng được đăng nhập.
File .cs3 có Android DEX sẽ được đánh dấu không tương thích, không thực thi.
Giai đoạn kế tiếp: UI đọc metadata + chọn repo, backend lưu trạng thái,
runtime JVM source-based có kiểm tra giấy phép và test provider độc lập,
sau đó mới tích hợp tìm kiếm/playback và đồng bộ.
