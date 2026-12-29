# NHẬT KÝ PHÁT TRIỂN (DEVLOG) – BÀI 08 (BT03 – NHÓM 07)

## Giai đoạn 1: Khảo sát yêu cầu & Thiết kế giao thức
- Xác định bài tập của Nhóm 07 theo công thức `(07 % 5) + 1 = 3` → **BT03: Phân phối tệp đồng thời qua multicast**.
- Tính tham số riêng bắt buộc:
  - Nhóm multicast: `239.255.7.1`
  - Cổng multicast: `5070`, cổng phản hồi unicast: `5071`
  - Định danh 4 byte: `M071`
  - TTL mặc định: `1`
  - Tỉ lệ mất gói giả lập: `5% × ((7 mod 3) + 1) = 10%`
- Thống nhất và hoàn thiện tài liệu thiết kế giao thức `PROTOCOL.md` trước khi viết mã nguồn:
  - Định nghĩa 4 loại gói tin nhị phân Big-Endian: `META` (1), `DATA` (2), `END_ROUND` (3), `NACK` (4).
  - Thiết kế nén danh sách khối thiếu dạng dải `[start, end]` để tối ưu kích thước gói NACK dưới MTU 1500 byte.

## Giai đoạn 2: Xây dựng lõi giao thức và ứng dụng cơ bản (6 điểm)
- Triển khai `ProtocolConfig.java` quản lý toàn bộ tham số Nhóm 07 (cho phép chỉnh động để đáp ứng thay đổi tại chỗ khi demo).
- Triển khai `NetworkUtils.java`: liệt kê giao diện mạng hỗ trợ multicast (`isUp && supportsMulticast && !isLoopback`), tính SHA-256.
- Triển khai `PacketCodec.java`: đóng gói/giải mã `ByteBuffer` cho `META`, `DATA`, `END_ROUND`, `NACK` và kiểm tra định danh `M071`.
- Triển khai `MulticastFileSender.java`: đọc tệp lớn (`≥ 20 MB`), chia khối `≤ 1024 byte`, phát lặp carousel với bộ điều tốc theo `gói/giây` dùng `System.nanoTime()`.
- Triển khai `MulticastFileReceiver.java`: tham gia nhóm trên `NetworkInterface` được chọn, ghi khối bằng `RandomAccessFile`, hiển thị `%` và số khối thiếu, loại bỏ & ghi log gói sai định danh vào `logs/invalid_packets.log`, kiểm tra SHA-256 khi nhận đủ.

## Giai đoạn 3: Triển khai yêu cầu nâng cao (4 điểm)
- Bổ sung cơ chế **NACK unicast** trên cổng `5071`:
  - Receiver chờ ngẫu nhiên (random backoff 50–450 ms) trước khi gửi gói NACK dạng dải `[start, end]`.
  - Sender chạy luồng `NackListenerThread` gộp yêu cầu từ tất cả Receiver vào `TreeSet<Integer>` và chỉ phát bù các khối được yêu cầu.
- Bổ sung công cụ **So sánh TCP** (`TcpBenchmark.java`):
  - Hỗ trợ `TcpReceiver` và `TcpSender` gửi tuần tự tới 1, 2, 3+ máy trên cổng TCP `5071`, kiểm tra SHA-256 và xuất log CSV.
- Xây dựng giao diện **Java Swing** (`MainApp.java`) 4 tab (Sender, Receiver, So sánh TCP, Công cụ kiểm thử) kết hợp chế độ CLI (`--cli`) và công cụ `TestTools.java` (tạo tệp mẫu 20 MB, phát gói sai định danh `M991`).

## Giai đoạn 4: Kiểm thử, đo đạc & Ghi log CSV
- Biên dịch trên Java SE (JDK 25 / tương thích Java 11+) không có lỗi/cảnh báo.
- Chạy kiểm thử tự động & thủ công các kịch bản:
  - Phân phối tệp 20 MB ở 0% mất gói (Carousel & NACK).
  - Phân phối tệp 20 MB khi có mất gói 10% (so sánh Không NACK vs Có NACK).
  - Tham gia giữa chừng (late joiner khi Sender đã phát ~50%).
  - Gửi gói sai định danh `M991` → xác minh Receiver loại bỏ và ghi `logs/invalid_packets.log`.
  - Tăng tốc độ gửi đến khi xuất hiện mất gói (ghi ngưỡng).
  - So sánh thời gian phân phối TCP tuần tự tới 1, 2, 3 máy với Multicast.
- Lưu toàn bộ log CSV trong thư mục `logs/`.

## Giai đoạn 5: Hoàn thiện tài liệu & Báo cáo Word
- Viết `README.md` hướng dẫn chi tiết từng bước cài đặt, biên dịch, cấu hình tường lửa, Wireshark, clumsy 10% và demo trên ≥ 3 máy.
- Hoàn thiện báo cáo `BAI08-NHOM07.docx` theo đúng biểu mẫu của khoa CNTT HUTECH.
