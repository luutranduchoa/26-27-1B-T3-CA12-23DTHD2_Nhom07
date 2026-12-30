# BÀI 08 – LẬP TRÌNH UDP MULTICAST (BT03 – NHÓM 07)
## Phân phối tệp đồng thời qua UDP Multicast (có Carousel, NACK Unicast & So sánh TCP)

---

## 1. Thông tin & Tham số riêng của Nhóm 07

Theo công thức đề bài `BTxx = (2 số cuối mã nhóm % 5) + 1 = (07 % 5) + 1 = 3` → **BT03: Phân phối tệp đồng thời qua multicast**.

| Tham số | Giá trị của Nhóm 07 | Ghi chú |
|---|---|---|
| **Địa chỉ nhóm Multicast** | `239.255.7.1` | `239.255.<mã nhóm>.1` |
| **Cổng Multicast (UDP)** | `5070` | `5000 + 10 × 7` |
| **Cổng Unicast (NACK & TCP)** | `5071` | `5070 + 1` (UDP cho NACK, TCP cho so sánh) |
| **Mã định danh 4 byte** | `M071` | `"M" + "07" + "1"` (ASCII: `4D 30 37 31`) |
| **TTL mặc định** | `1` | Trong cùng mạng LAN |
| **Tỉ lệ mất gói giả lập** | `10%` | `5% × ((7 mod 3) + 1)` |
| **Kích thước khối dữ liệu** | `≤ 1024 byte` | Mặc định `1024 byte` |

---

## 2. Yêu cầu môi trường

- **Java SE Development Kit (JDK) 11 trở lên** (đã kiểm thử thành công trên JDK 25). Không cần cài thêm thư viện ngoài (thuần Java Standard Library + Java Swing).
- **Tối thiểu 3 máy vật lý** trong cùng mạng LAN (khuyến nghị dùng **Wi-Fi Hotspot từ điện thoại** hoặc **router/switch riêng** vì Wi-Fi công cộng/trường học thường chặn gói Multicast).
- Công cụ hỗ trợ kiểm thử & minh chứng:
  - **Wireshark** (bắt gói Multicast, NACK Unicast và IGMP).
  - **clumsy** (Windows, chạy quyền Administrator trên máy nhận) hoặc **tc netem** (Linux) để tạo mất gói `10%`.

---

## 3. Cấu trúc thư mục dự án

```text
Bai08/
├── src/vn/hutech/nhom07/bt03/
│   ├── ProtocolConfig.java        # Cấu hình tham số Nhóm 07 (239.255.7.1, 5070, 5071, M071, TTL=1)
│   ├── NetworkUtils.java          # Liệt kê card mạng multicast, tính SHA-256, định dạng thời gian
│   ├── PacketCodec.java           # Đóng gói/giải mã nhị phân META, DATA, END_ROUND, NACK & nén dải thiếu
│   ├── MulticastFileSender.java   # Bên gửi: chia khối ≤1024B, carousel điều tốc, luồng nhận & gộp NACK
│   ├── MulticastFileReceiver.java # Bên nhận: joinGroup, RandomAccessFile, lọc M071, NACK backoff, SHA-256
│   ├── TcpBenchmark.java          # So sánh phân phối tệp tuần tự qua TCP tới 1, 2, 3+ máy (cổng 5071)
│   ├── TestTools.java             # Tạo tệp mẫu 20 MB & gửi gói sai định danh (M991)
│   └── MainApp.java               # Giao diện Java Swing 4 tab + chế độ dòng lệnh (--cli)
├── logs/                          # Tệp log CSV đo đạc & invalid_packets.log
├── build.bat                      # Script biên dịch nhanh trên Windows
├── run.bat                        # Script chạy ứng dụng nhanh trên Windows
├── PROTOCOL.md                    # Tài liệu thiết kế giao thức nhị phân & sơ đồ luồng
├── DEVLOG.md                      # Nhật ký phát triển
├── BAI08-NHOM07.docx              # Báo cáo hoàn chỉnh của Nhóm 07
└── README.md                      # Tài liệu hướng dẫn này
```

---

## 4. Cách biên dịch và khởi chạy

### Cách 1: Dùng script nhanh trên Windows (Khuyên dùng)
1. Mở thư mục `Bai08`.
2. Nhấp đúp **`build.bat`** (hoặc chạy `.\build.bat` trong PowerShell/CMD) để biên dịch toàn bộ mã nguồn vào thư mục `out/`.
3. Nhấp đúp **`run.bat`** (hoặc chạy `.\run.bat`) để mở giao diện đồ họa **Java Swing**.

### Cách 2: Chạy bằng lệnh thủ công (Windows / Linux / macOS)
Mở Terminal/PowerShell tại thư mục gốc `Bai08`:

```powershell
# Tạo thư mục chứa file .class và biên dịch
mkdir out
javac -encoding UTF-8 -d out src/vn/hutech/nhom07/bt03/*.java

# Khởi chạy giao diện đồ họa (GUI)
java -Dfile.encoding=UTF-8 -cp out vn.hutech.nhom07.bt03.MainApp
```

---

## 5. Hướng dẫn chi tiết chạy & kiểm thử trên ≥ 3 máy LAN

### Bước 0: Chuẩn bị mạng & Tường lửa (chạy trên Terminal bình thường, KHÔNG cần Administrator)
1. Kết nối cả 3–4 máy vào **cùng một mạng Wi-Fi Hotspot điện thoại hoặc Switch LAN**.
2. Mở **Terminal / CMD / PowerShell bình thường** (không cần quyền Administrator), kiểm tra IP và tên card mạng trên từng máy (chụp ảnh để dán vào Mục 1.1 của báo cáo):
   ```powershell
   hostname
   ipconfig
   ```
3. **Cho phép Java qua Tường lửa (không cần gõ lệnh Admin):**
   - Bạn chỉ cần chạy luôn `run.bat` (hoặc chạy `MainApp.java` trên NetBeans).
   - Khi cửa sổ **Windows Security Alert** tự bật lên hỏi về `Java(TM) Platform SE binary`, tích chọn cả **Private networks** và **Public networks** rồi bấm **Allow access** là xong!
   - *(Chỉ khi máy vẫn bị chặn cổng 5070/5071 mới cần tùy chọn mở PowerShell quyền Administrator để chạy 3 lệnh `netsh advfirewall` ở Tab 4).*
4. *(Tùy chọn – chạy được trên Terminal bình thường)* Khi Receiver đang chạy, kiểm tra máy đã gia nhập nhóm `239.255.7.1`:
   - Windows: `netsh interface ipv4 show joins`
   - Linux: `ip maddr show`
   - macOS: `netstat -g`

---

### Bước 1: Chạy kịch bản cơ bản – Phân phối tệp 20 MB cho 3 máy (và máy vào giữa chừng)
1. **Trên Máy B và Máy C (Receiver 1 & 2)**:
   - Mở `run.bat` → chọn tab **`2. Multicast Receiver`**.
   - Ở mục **Card mạng (NIC)**: chọn đúng card **Wi-Fi / Ethernet LAN** cùng dải IP với Máy A (tránh chọn card ảo VMware/VirtualBox/Tailscale).
   - Giữ nguyên Nhóm `239.255.7.1`, Cổng `5070`, Mã định danh `M071`, tích chọn **Bật NACK**.
   - Bấm **`Tham gia nhóm & Nhận tệp`**.
2. **Trên Máy A (Sender)**:
   - Mở `run.bat` → chọn tab **`1. Multicast Sender`**.
   - Chọn đúng **Card mạng (NIC)** LAN/Wi-Fi.
   - Bấm **`Tạo tệp 20 MB`** (tạo nhanh tệp `test_data/sample_20mb.bin` đúng 20 MB kèm mã SHA-256) hoặc bấm `Chọn tệp...` để chọn tệp ≥ 20 MB bất kỳ.
   - Đặt tốc độ gửi khoảng **`2000`** gói/giây (trên Wi-Fi) hoặc **`5000`** gói/giây (trên LAN dây), `TTL = 1`, `Bật NACK = Có`.
   - Bấm **`Bắt đầu phát (Start)`**.
3. **Trên Máy D (Receiver 3 – vào giữa chừng lúc ~50%)**:
   - Đợi thanh tiến độ trên Máy A chạy đến khoảng **50%** ở Vòng 1, sau đó mới bấm **`Tham gia nhóm & Nhận tệp`** trên Máy D.
   - Quan sát: Máy D sẽ tự động bắt gói `META` định kỳ, ghi phần `50% → 100%`, sau đó gửi NACK xin bù phần `0% → 50%` và hoàn thành với trạng thái **`SHA-256: KHỚP 100%`**.

> **Mẹo chụp ảnh minh chứng:** Thanh tiêu đề trên cùng của ứng dụng đã hiển thị sẵn **Hostname / IP** và **Đồng hồ hệ thống chạy theo thời gian thực**, giúp ảnh chụp màn hình đáp ứng đúng yêu cầu chấm điểm.

---

### Bước 2: Chạy kịch bản mất gói 10% (clumsy) – So sánh Có NACK và Không NACK
1. Tải và mở **clumsy** bằng quyền **Administrator** trên **Máy C (máy nhận)**:
   - **Filter**: `udp.DstPort == 5070`
   - Đánh dấu chọn **`Drop`**, nhập **Chance (%) = `10.0`** (tỉ lệ riêng của Nhóm 07).
   - Bấm **`Start`**.
2. **Lần đo A (CÓ NACK)**:
   - Bật checkbox **`Bật NACK`** trên cả Sender và Receiver.
   - Phát tệp 20 MB và ghi lại thời gian hoàn thành, số vòng, số gói bù và xác nhận **`SHA-256: KHỚP 100%`** trên Máy C.
3. **Lần đo B (KHÔNG NACK – Carousel thuần)**:
   - Bỏ chọn **`Bật NACK`** trên cả Sender và Receiver, đặt `Số vòng tối đa = 8`.
   - Phát lại tệp 20 MB và so sánh thời gian, số vòng và số gói trùng với Lần đo A.
4. Đo xong nhớ bấm **`Stop`** trên clumsy!

*(Lưu ý: Trên Linux dùng `sudo tc qdisc add dev eth0 root netem loss 10%` trên máy gửi; tắt bằng `sudo tc qdisc del dev eth0 root`.)*

---

### Bước 3: Chạy kịch bản lỗi – Gửi gói sai định danh (`M991`)
1. Khi Receiver đang chạy ở tab `2. Multicast Receiver`, mở tab **`4. Công cụ kiểm thử & Lệnh`** (trên Máy A hoặc Máy D).
2. Chọn đúng card mạng LAN/Wi-Fi và bấm **`Gửi 5 gói sai định danh (M991) vào 239.255.7.1:5070`**.
3. Quan sát trên Receiver: bộ đếm **`Sai định danh`** tăng lên `5`, nhật ký hiển thị `LOẠI GÓI SAI ĐỊNH DANH`, đồng thời tệp **`logs/invalid_packets.log`** ghi đầy đủ thời điểm, IP nguồn và mã header sai `[4D 39 39 31]`.

---

### Bước 4: Chạy kịch bản tăng tốc độ gửi tìm ngưỡng mất gói
1. Tắt clumsy (0% mất gói nhân tạo).
2. Trên Sender, tăng dần **Tốc độ (gói/giây)**: `1000` → `2000` → `5000` → `10000` → `20000` → `30000`.
3. Theo dõi chỉ số **`Mất vòng 1 (%)`** trên Receiver để xác định ngưỡng tốc độ mà tại đó bộ đệm nhận (`SO_RCVBUF`) / Wi-Fi bắt đầu rơi gói và ghi lại vào báo cáo.

---

### Bước 5: So sánh thời gian phân phối TCP tuần tự (1, 2, 3 máy)
1. Trên Máy B, C, D: mở tab **`3. So sánh TCP (1-3 máy)`** → giữ cổng TCP **`5071`** → bấm **`Bật TCP Receiver`**.
2. Trên Máy A: mở tab **`3. So sánh TCP (1-3 máy)`**:
   - Chọn tệp `sample_20mb.bin`.
   - Nhập danh sách IP:cổng:
     - Đo 1 máy: `192.168.1.11:5071`
     - Đo 2 máy: `192.168.1.11:5071, 192.168.1.12:5071`
     - Đo 3 máy: `192.168.1.11:5071, 192.168.1.12:5071, 192.168.1.13:5071`
   - Bấm **`Gửi tuần tự TCP & Đo thời gian`**.
3. Kết quả chi tiết từng máy và tổng thời gian được tự động lưu vào **`logs/tcp_benchmark_*.csv`**.

---

### Bước 6: Kiểm chứng bằng Wireshark
Mở Wireshark trên máy gửi và máy nhận, chọn đúng card mạng LAN/Wi-Fi, sử dụng các bộ lọc sau:
- Xem gói dữ liệu Multicast (`META`, `DATA`, `END_ROUND`):
  ```text
  ip.dst == 239.255.7.1 && udp.port == 5070
  ```
- Xem gói phản hồi `NACK` Unicast:
  ```text
  udp.port == 5071
  ```
- Xem gói tham gia / rời nhóm IGMP:
  ```text
  igmp
  ```

---

## 6. Hướng dẫn sử dụng chế độ dòng lệnh (CLI)

Ứng dụng hỗ trợ chạy không cần giao diện bằng tham số `--cli` (tiện cho Linux/SSH hoặc viết script đo tự động):

```powershell
# 1. Liệt kê card mạng hỗ trợ multicast
java -cp out vn.hutech.nhom07.bt03.MainApp --cli interfaces

# 2. Tạo tệp kiểm thử 20 MB
java -cp out vn.hutech.nhom07.bt03.MainApp --cli genfile test_data/sample_20mb.bin 20

# 3. Chạy Multicast Receiver (thay --nic bằng IP card LAN hoặc 127.0.0.1 khi test cục bộ)
java -cp out vn.hutech.nhom07.bt03.MainApp --cli recv received_files --nic 192.168.1.11 --nack on

# 4. Chạy Multicast Sender
java -cp out vn.hutech.nhom07.bt03.MainApp --cli send test_data/sample_20mb.bin --nic 192.168.1.10 --rate 2000 --rounds 10 --nack on --ttl 1

# 5. Gửi 5 gói sai định danh M991
java -cp out vn.hutech.nhom07.bt03.MainApp --cli send-invalid --nic 192.168.1.10 --wrong M991 --count 5

# 6. Chạy TCP Receiver & TCP Sender so sánh
java -cp out vn.hutech.nhom07.bt03.MainApp --cli tcp-recv received_tcp --port 5071
java -cp out vn.hutech.nhom07.bt03.MainApp --cli tcp-send test_data/sample_20mb.bin 192.168.1.11:5071,192.168.1.12:5071,192.168.1.13:5071
```

---

## 7. Chuẩn bị cho yêu cầu thay đổi tại chỗ khi bảo vệ tại lớp

Trong quá trình trình bày, giảng viên có thể yêu cầu thay đổi ngay tại chỗ. Ứng dụng đã thiết kế sẵn các ô cấu hình để thực hiện trong vài giây:
- **Đổi địa chỉ nhóm / cổng**: Sửa trực tiếp ô `Nhóm Multicast` / `Cổng Multicast` trên cả Sender và Receiver.
- **Đặt `TTL = 0` và dự đoán kết quả**: Chỉnh ô `TTL` từ `1` → `0`. *Dự đoán:* gói multicast bị giới hạn trong phạm vi host nội bộ (chỉ các tiến trình trên cùng Máy A nhận được, không đi ra mạng LAN sang Máy B/C).
- **Bật mất gói 20%**: Đổi `Chance (%)` trên clumsy từ `10.0` → `20.0` và chạy lại với `Bật NACK` để chứng minh tệp vẫn khớp SHA-256.
- **Tắt đột ngột 1 máy nhận giữa chừng**: Tắt cửa sổ Receiver trên Máy C; chứng minh Sender và các máy nhận còn lại không bị ảnh hưởng.

---

## 8. Xử lý sự cố thường gặp

| Hiện tượng | Nguyên nhân | Cách khắc phục |
|---|---|---|
| Wireshark máy gửi thấy gói đi nhưng máy nhận không nhận được | Wi-Fi trường/công cộng chặn Multicast hoặc tường lửa Windows chặn cổng 5070 | Dùng **Wi-Fi Hotspot điện thoại** hoặc **switch riêng**; chạy 3 lệnh `netsh advfirewall` ở Bước 0 |
| Gửi không đi hoặc nhận 0 gói dù cùng mạng | Chọn nhầm card mạng ảo (VMware, VirtualBox, VPN Tailscale/ZeroTier) | Kiểm tra IP bằng `ipconfig`, chọn đúng card Wi-Fi/Ethernet thật trong ô `Card mạng (NIC)` |
| Receiver không gửi được NACK về Sender | Tường lửa trên Máy A (Sender) chặn UDP cổng `5071` | Chạy lệnh mở cổng `UDP 5071` trên Máy A |

---

## 9. Checklist trước khi nộp bài (Nhóm 07)

1. Mở **`BAI08-NHOM07.docx`**:
   - Điền **Lớp**, **Họ và tên**, **MSSV** thật của các thành viên trong bảng thành viên.
   - Chèn ảnh chụp `ipconfig`, ảnh chụp giao diện 3 máy, ảnh Wireshark & clumsy 10% (nếu chạy trên 3 máy thật thì cập nhật thêm số liệu 3 lần đo vào Mục 2.2).
   - Xuất sang PDF (`BAI08-NHOM07.pdf`) theo hướng dẫn nộp bài.
2. Nén mã nguồn thành **`BAI08-NHOM07-SRC.zip`** bao gồm: thư mục `.git/`, `src/`, `logs/`, `README.md`, `PROTOCOL.md`, `DEVLOG.md`, `build.bat`, `run.bat`.
3. Upload video demo lên Google Drive (mở quyền xem) và dán link vào báo cáo (nếu nộp video).
