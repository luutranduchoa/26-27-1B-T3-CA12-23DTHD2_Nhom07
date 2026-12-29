# THIẾT KẾ GIAO THỨC ỨNG DỤNG – BÀI 08 (BT03)
## Phân phối tệp đồng thời qua UDP Multicast – Nhóm 07

---

## 1. Thông số riêng của Nhóm 07

| Tham số | Công thức | Giá trị của Nhóm 07 |
|---|---|---|
| Mã nhóm | 2 chữ số | `07` |
| Đề bài được giao | `(07 % 5) + 1 = 3` | **BT03 – Phân phối tệp đồng thời qua multicast** |
| Địa chỉ nhóm Multicast | `239.255.<mã nhóm>.k` | `239.255.7.1` |
| Cổng Multicast (UDP) | `5000 + 10 × 7` | `5070` |
| Cổng phản hồi Unicast | `cổng multicast + 1` | `5071` (UDP cho NACK; TCP cho benchmark so sánh) |
| Mã định danh 4 byte | `"M" + "07" + "1"` | `M071` (ASCII: `0x4D 0x30 0x37 0x31`) |
| TTL mặc định | Theo đề | `1` (chỉ trong cùng mạng LAN) |
| Tỉ lệ mất gói kiểm thử | `5% × ((7 mod 3) + 1)` | `10%` |
| Kích thước khối dữ liệu | `≤ 1024 byte` | `1024 byte` (mặc định) |

---

## 2. Sơ đồ thành phần và luồng dữ liệu

### 2.1. Sơ đồ triển khai trên ≥ 3 máy trong LAN

```
                        +-------------------------------------------+
                        |   MÁY 1 – SENDER (VD: 192.168.1.10)       |
                        |  - Main/GUI Thread: điều khiển, chọn file |
                        |  - SenderThread: phát META/DATA/END_ROUND |
                        |    với tốc độ cấu hình (gói/giây), TTL=1  |
                        |  - NackListenerThread: nghe UDP :5071,    |
                        |    gom & khử trùng danh sách khối thiếu   |
                        +-------------------+-----------------------+
                                            |
              UDP Multicast (239.255.7.1:5070)     ^  UDP Unicast NACK
              [META, DATA, END_ROUND]              |  (192.168.1.10:5071)
                                            |      |  (có random backoff)
                     +----------------------+------+----------------------+
                     |                      |                             |
                     v                      v                             v
       +-----------------------+  +-----------------------+  +-----------------------+
       | MÁY 2 – RECEIVER 1    |  | MÁY 3 – RECEIVER 2    |  | MÁY 4 – RECEIVER 3    |
       | (VD: 192.168.1.11)    |  | (VD: 192.168.1.12)    |  | (VD: 192.168.1.13)    |
       | - ReceiveThread:      |  | - ReceiveThread:      |  | - ReceiveThread:      |
       |   joinGroup(239.255.  |  |   joinGroup(239.255.  |  |   (có thể vào lúc     |
       |   7.1:5070, nif)      |  |   7.1:5070, nif)      |  |   Sender phát 50%     |
       | - RandomAccessFile    |  | - clumsy Drop 10%     |  |   hoặc kiểm thử mất   |
       | - NackSchedulerThread |  | - NackSchedulerThread |  |   gói 10%)            |
       | - SHA-256 Verifier    |  | - SHA-256 Verifier    |  | - SHA-256 Verifier    |
       +-----------------------+  +-----------------------+  +-----------------------+
```

### 2.2. Các luồng (Threads) chính
1. **Bên gửi (`MulticastFileSender`)**:
   - `SenderThread`: đọc tệp nguồn bằng `RandomAccessFile`, phát định kỳ gói `META`, phát các gói `DATA` theo tốc độ `packetsPerSec` (điều tốc bằng `System.nanoTime()`), phát `END_ROUND` cuối mỗi vòng. Nếu bật NACK, chờ hết cửa sổ gom NACK rồi chỉ phát bù các khối trong tập yêu cầu.
   - `NackListenerThread`: lắng nghe `DatagramSocket(5071)` liên tục, kiểm tra định danh `M071`, giải mã các dải `[start, end]` và gộp vào `Set<Integer> requestedChunks` (thread-safe).
   - `UI/EDT Thread` (Swing): cập nhật tiến độ, thông lượng, log qua `SwingUtilities.invokeLater`.
2. **Bên nhận (`MulticastFileReceiver`)**:
   - `ReceiveThread`: tạo `MulticastSocket(5070)`, gọi `joinGroup(new InetSocketAddress(group, 5070), nif)`, lặp `receive(dp)`. Kiểm tra `M071` (sai thì loại bỏ & ghi log `logs/invalid_packets.log`). Ghi dữ liệu vào `RandomAccessFile` tại vị trí `(long) chunkIndex * chunkSize`, đánh dấu `BitSet received`.
   - `NackSchedulerThread` (`ScheduledExecutorService`): khi nhận `END_ROUND` (hoặc quá thời gian không nhận thêm gói mới khi chưa đủ khối), chờ ngẫu nhiên `50 – 450 ms` (random backoff) rồi nén các khối thiếu thành danh sách dải `[start, end]` và gửi gói `NACK` unicast tới `SenderIP:5071`.
   - `UI/EDT Thread` (Swing): cập nhật `%` hoàn thành, số khối thiếu, trạng thái kiểm tra SHA-256.

---

## 3. Định dạng gói tin (Binary Protocol – Big-Endian)

Mọi số nguyên nhiều byte (`short`, `int`, `long`) được mã hóa theo chuẩn **Big-Endian (Network Byte Order)** sử dụng `java.nio.ByteBuffer`.
Mọi gói tin bắt buộc bắt đầu bằng **4 byte định danh `M071`** + **1 byte loại gói (`type`)**.

### 3.1. Bảng mã loại thông điệp (`type`)

| Giá trị | Tên gói | Hướng truyền | Giao thức / Đích | Mô tả |
|---|---|---|---|---|
| `1` | `META` | Sender → Receivers | UDP Multicast `239.255.7.1:5070` | Thông tin tệp (tên, kích thước, tổng khối, SHA-256), phát lặp định kỳ |
| `2` | `DATA` | Sender → Receivers | UDP Multicast `239.255.7.1:5070` | Một khối dữ liệu tệp (`≤ 1024 byte`) |
| `3` | `END_ROUND` | Sender → Receivers | UDP Multicast `239.255.7.1:5070` | Đánh dấu kết thúc 1 vòng phát (carousel hoặc phát bù NACK) |
| `4` | `NACK` | Receiver → Sender | UDP Unicast `SenderIP:5071` | Danh sách dải khối thiếu `[start, end]` yêu cầu phát bù |

---

### 3.2. Gói `META` (Type = `1`, Multicast)

Phát lặp ở đầu mỗi vòng và xen kẽ mỗi 250 gói `DATA` để máy tham gia giữa chừng (late joiner) tự động nhận biết thông tin tệp.

| STT | Trường | Số byte | Kiểu dữ liệu | Ý nghĩa |
|---|---|---|---|---|
| 1 | `magic` | 4 | ASCII | Định danh nhóm & phiên bản: `"M071"` |
| 2 | `type` | 1 | `byte` | `1` (`META`) |
| 3 | `fileId` | 4 | `int` | Mã định danh phiên truyền tệp (ngẫu nhiên/hash) |
| 4 | `fileSize` | 8 | `long` | Tổng kích thước tệp (byte) |
| 5 | `totalChunks` | 4 | `int` | Tổng số khối (`ceil(fileSize / chunkSize)`) |
| 6 | `chunkSize` | 2 | `short` | Kích thước chuẩn mỗi khối (byte, mặc định `1024`) |
| 7 | `sha256` | 32 | `byte[32]` | Mã băm SHA-256 (256-bit) của tệp gốc |
| 8 | `unicastPort` | 2 | `short` | Cổng UDP unicast của Sender để nhận NACK (`5071`) |
| 9 | `fileNameLen` | 2 | `short` | Độ dài mảng byte của tên tệp UTF-8 |
| 10 | `fileName` | `n` | UTF-8 | Tên tệp gốc |

*Tổng kích thước*: `59 + fileNameLen` byte.

---

### 3.3. Gói `DATA` (Type = `2`, Multicast)

| STT | Trường | Số byte | Kiểu dữ liệu | Ý nghĩa |
|---|---|---|---|---|
| 1 | `magic` | 4 | ASCII | Định danh nhóm & phiên bản: `"M071"` |
| 2 | `type` | 1 | `byte` | `2` (`DATA`) |
| 3 | `fileId` | 4 | `int` | Mã tệp (phải khớp với `META.fileId`) |
| 4 | `chunkIndex` | 4 | `int` | Số thứ tự khối (`0` đến `totalChunks - 1`) |
| 5 | `totalChunks` | 4 | `int` | Tổng số khối của tệp |
| 6 | `roundNumber` | 2 | `short` | Số thứ tự vòng phát hiện tại (`1, 2, 3...`) |
| 7 | `dataLen` | 2 | `short` | Độ dài dữ liệu thực tế trong gói (`1 .. 1024`) |
| 8 | `data` | `dataLen` | `byte[]` | Nội dung nhị phân của khối tệp |

*Tổng kích thước*: `21 + dataLen ≤ 1045 byte` (nhỏ hơn Ethernet MTU 1500 byte → tránh phân mảnh IP).

---

### 3.4. Gói `END_ROUND` (Type = `3`, Multicast)

Được gửi 3 lần liên tiếp (cách nhau 20 ms) ở cuối mỗi vòng để giảm khả năng bị mất trên đường truyền.

| STT | Trường | Số byte | Kiểu dữ liệu | Ý nghĩa |
|---|---|---|---|---|
| 1 | `magic` | 4 | ASCII | Định danh nhóm & phiên bản: `"M071"` |
| 2 | `type` | 1 | `byte` | `3` (`END_ROUND`) |
| 3 | `fileId` | 4 | `int` | Mã tệp |
| 4 | `roundNumber` | 2 | `short` | Số vòng vừa kết thúc |
| 5 | `nackWindowMs` | 2 | `short` | Thời gian (ms) Sender chờ gom NACK trước khi phát bù (mặc định `600`) |

*Tổng kích thước*: `13 byte`.

---

### 3.5. Gói `NACK` (Type = `4`, Unicast UDP tới `SenderIP:5071`)

Receiver nén các chỉ số khối còn thiếu liên tiếp thành các dải `[startIndex, endIndex]` (ví dụ thiếu khối 120, 121, ..., 135 → chỉ cần 1 dải `(120, 135)` tốn 8 byte thay vì 64 byte). Tối đa 150 dải/gói (`1215 byte < MTU`). Nếu nhiều hơn 150 dải, Receiver chia thành nhiều gói `NACK`.

| STT | Trường | Số byte | Kiểu dữ liệu | Ý nghĩa |
|---|---|---|---|---|
| 1 | `magic` | 4 | ASCII | Định danh nhóm & phiên bản: `"M071"` |
| 2 | `type` | 1 | `byte` | `4` (`NACK`) |
| 3 | `fileId` | 4 | `int` | Mã tệp đang nhận |
| 4 | `receiverId` | 4 | `int` | Định danh phiên Receiver (phục vụ ghi log) |
| 5 | `rangeCount` | 2 | `short` | Số lượng dải thiếu trong gói (`1 .. 150`) |
| 6 | `ranges` | `8 × rangeCount` | `(int, int)[]` | Danh sách cặp `(startIndex, endIndex)` bao gồm cả 2 đầu |

*Tổng kích thước*: `15 + 8 × rangeCount ≤ 1215 byte`.

---

## 4. Xử lý ngoại lệ và cơ chế đảm bảo tin cậy

1. **Loại bỏ gói sai định danh**:
   - Mọi gói nhận được trên cổng `5070` hoặc `5071` có kích thước `< 5 byte` hoặc 4 byte đầu khác `"M071"` đều bị hủy ngay lập tức và ghi log vào `logs/invalid_packets.log` gồm thời điểm, IP:cổng nguồn, chuỗi 4 byte sai (ASCII & Hex).
2. **Tham gia giữa chừng (Late Joiner)**:
   - Khi Receiver khởi động lúc Sender đã phát 50%, gói `META` phát xen kẽ giúp Receiver biết ngay `fileName`, `fileSize`, `totalChunks`, `sha256` để cấp phát tệp và ghi các khối từ 50%→100% đúng vị trí bằng `RandomAccessFile.seek((long) chunkIndex * chunkSize)`. Các khối 0%→50% sẽ được nhận ở vòng carousel tiếp theo hoặc qua cơ chế NACK.
3. **Chống bão NACK (NACK Implosion Suppression)**:
   - Receiver không gửi NACK ngay khi nhận `END_ROUND` mà chờ ngẫu nhiên `50 .. (nackWindowMs - 100) ms`.
   - Sender mở cửa sổ gom trong `nackWindowMs` (600 ms), gộp toàn bộ các khối thiếu từ mọi Receiver vào `TreeSet<Integer>` (khử trùng lặp hoàn toàn), sau đó chỉ phát bù mỗi khối **đúng 1 lần** qua multicast.
4. **Kiểm tra toàn vẹn SHA-256**:
   - Ngay khi `receivedCount == totalChunks`, Receiver đóng `RandomAccessFile`, tính SHA-256 trên toàn bộ tệp vừa ghi và so sánh từng byte với `META.sha256`. Chỉ đánh dấu hoàn thành thành công khi SHA-256 khớp 100%.
