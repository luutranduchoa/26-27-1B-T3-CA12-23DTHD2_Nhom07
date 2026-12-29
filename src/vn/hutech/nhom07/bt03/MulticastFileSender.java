package vn.hutech.nhom07.bt03;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bên gửi tệp qua UDP Multicast (BT03 - Nhóm 07).
 * Hỗ trợ:
 * - Chia tệp thành khối <= 1024 byte, phát lặp nhiều vòng (carousel) với tốc độ cấu hình (gói/giây).
 * - Phát lặp định kỳ gói META (tên tệp, kích thước, SHA-256) cho máy vào giữa chừng.
 * - Chế độ NACK (yêu cầu nâng cao): lắng nghe UDP unicast cổng 5071, gộp danh sách khối thiếu
 *   từ nhiều Receiver và chỉ phát bù đúng các khối được yêu cầu.
 * - Ghi log CSV kết quả phân phối vào thư mục logs/.
 */
public class MulticastFileSender {

    public interface Listener {
        void onLog(String message);
        void onProgress(int round, int sentInRound, int totalInRound, long totalPacketsSent,
                        double actualPps, long nackChunksReceived, boolean repairRound);
        void onFinished(SendSummary summary);
    }

    public static class SendSummary {
        public final String fileName;
        public final long fileSize;
        public final int totalChunks;
        public final String sha256Hex;
        public final int roundsExecuted;
        public final long totalDataPacketsSent;
        public final long totalRepairPacketsSent;
        public final long elapsedMs;
        public final double avgMbps;
        public final boolean nackEnabled;
        public final int targetPps;
        public final String csvLogPath;

        public SendSummary(String fileName, long fileSize, int totalChunks, String sha256Hex,
                           int roundsExecuted, long totalDataPacketsSent, long totalRepairPacketsSent,
                           long elapsedMs, double avgMbps, boolean nackEnabled, int targetPps, String csvLogPath) {
            this.fileName = fileName;
            this.fileSize = fileSize;
            this.totalChunks = totalChunks;
            this.sha256Hex = sha256Hex;
            this.roundsExecuted = roundsExecuted;
            this.totalDataPacketsSent = totalDataPacketsSent;
            this.totalRepairPacketsSent = totalRepairPacketsSent;
            this.elapsedMs = elapsedMs;
            this.avgMbps = avgMbps;
            this.nackEnabled = nackEnabled;
            this.targetPps = targetPps;
            this.csvLogPath = csvLogPath;
        }
    }

    private final ProtocolConfig config;
    private final NetworkInterface networkInterface;
    private final File file;
    private final Listener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);

    // Tập hợp các khối thiếu được gom từ nhiều Receiver (thread-safe, tự khử trùng & sắp xếp tăng dần)
    private final Set<Integer> pendingNackChunks = Collections.synchronizedSet(new TreeSet<>());
    private final AtomicLong totalNackPackets = new AtomicLong(0);
    private final AtomicLong totalNackChunksRequested = new AtomicLong(0);

    private volatile int activeFileId;
    private Thread senderThread;
    private Thread nackThread;
    private DatagramSocket nackSocket;

    public MulticastFileSender(ProtocolConfig config, NetworkInterface networkInterface,
                               File file, Listener listener) {
        this.config = config;
        this.networkInterface = networkInterface;
        this.file = file;
        this.listener = listener;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) return;
        senderThread = new Thread(this::runSender, "MulticastSenderThread");
        senderThread.start();
    }

    public void stop() {
        running.set(false);
        if (nackSocket != null && !nackSocket.isClosed()) {
            nackSocket.close();
        }
        if (senderThread != null) {
            senderThread.interrupt();
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    public void join() throws InterruptedException {
        if (senderThread != null) {
            senderThread.join();
        }
    }

    private void log(String msg) {
        if (listener != null) {
            listener.onLog("[" + NetworkUtils.nowTimestamp() + "] " + msg);
        }
    }

    private void runSender() {
        long startAllMs = System.currentTimeMillis();
        long totalDataSent = 0;
        long totalRepairSent = 0;
        int roundsExecuted = 0;
        String sha256Hex = "";
        int totalChunks = 0;

        File logsDir = new File("logs");
        if (!logsDir.exists()) logsDir.mkdirs();
        String csvPath = "logs/sender_multicast_" + NetworkUtils.fileTimestamp() + ".csv";

        try (PrintWriter csv = new PrintWriter(new FileWriter(csvPath))) {
            csv.println("round,mode,chunks_sent,round_duration_ms,actual_pps,nack_packets_total,nack_chunks_queued");

            if (!file.exists() || !file.isFile()) {
                log("LỖI: Không tìm thấy tệp nguồn: " + file.getAbsolutePath());
                return;
            }

            long fileSize = file.length();
            int chunkSize = config.getChunkSize();
            totalChunks = (int) ((fileSize + chunkSize - 1) / chunkSize);
            if (totalChunks == 0) totalChunks = 1;

            log("Đang tính SHA-256 cho tệp: " + file.getName() + " (" + NetworkUtils.formatBytes(fileSize) + ")...");
            byte[] sha256 = NetworkUtils.computeSha256(file);
            sha256Hex = NetworkUtils.toHex(sha256);
            activeFileId = new Random().nextInt(Integer.MAX_VALUE - 1) + 1;

            log(String.format("Sẵn sàng phát tệp | fileId=%d | totalChunks=%d | chunkSize=%d B | SHA-256=%s",
                    activeFileId, totalChunks, chunkSize, sha256Hex));
            log(String.format("Cấu hình: group=%s:%d | unicastNACK=%d | magic=%s | TTL=%d | tốc độ=%d gói/giây | NACK=%s | maxRounds=%d",
                    config.getMulticastIp(), config.getMulticastPort(), config.getUnicastPort(),
                    config.getMagic(), config.getTtl(), config.getPacketsPerSec(),
                    config.isNackEnabled() ? "BẬT" : "TẮT", config.getMaxRounds()));

            // Khởi động luồng lắng nghe NACK unicast nếu bật NACK
            if (config.isNackEnabled()) {
                startNackListener(totalChunks);
            }

            InetAddress group = InetAddress.getByName(config.getMulticastIp());
            PacketCodec.MetaPacket meta = new PacketCodec.MetaPacket(
                    activeFileId, fileSize, totalChunks, chunkSize, sha256,
                    config.getUnicastPort(), file.getName());
            byte[] metaBytes = PacketCodec.encodeMeta(config.getMagic(), meta);

            try (MulticastSocket ms = new MulticastSocket();
                 RandomAccessFile raf = new RandomAccessFile(file, "r")) {

                if (networkInterface != null) {
                    ms.setNetworkInterface(networkInterface);
                }
                ms.setTimeToLive(config.getTtl());
                ms.setSendBufferSize(ProtocolConfig.SOCKET_BUFFER_BYTES);

                byte[] chunkBuf = new byte[chunkSize];
                int idleRepairCycles = 0;

                for (int round = 1; round <= config.getMaxRounds() && running.get(); round++) {
                    roundsExecuted = round;
                    boolean isRepairRound = false;
                    List<Integer> chunksToSend;

                    if (round == 1 || !config.isNackEnabled()) {
                        // Vòng 1 hoặc chế độ Carousel thuần (không NACK): phát toàn bộ các khối
                        chunksToSend = null; // null nghĩa là duyệt 0 .. totalChunks - 1
                        log(String.format("=== Bắt đầu Vòng %d (FULL CAROUSEL: %d khối) ===", round, totalChunks));
                    } else {
                        // Chế độ NACK: lấy danh sách các khối thiếu đã gom từ tất cả Receiver
                        List<Integer> drained;
                        synchronized (pendingNackChunks) {
                            drained = new ArrayList<>(pendingNackChunks);
                            pendingNackChunks.clear();
                        }
                        if (drained.isEmpty()) {
                            idleRepairCycles++;
                            if (idleRepairCycles >= 2) {
                                log("Không còn yêu cầu NACK nào từ các máy nhận sau 2 lần kiểm tra → Kết thúc phân phối sớm!");
                                break;
                            }
                            log("Chưa nhận NACK mới, phát nhắc META + END_ROUND và chờ thêm...");
                            sendMetaBurst(ms, metaBytes, group, 2);
                            sendEndRoundBurst(ms, activeFileId, round - 1, group);
                            sleepQuietly(config.getNackWindowMs());
                            round--; // không tính là 1 vòng phát dữ liệu
                            continue;
                        }
                        idleRepairCycles = 0;
                        isRepairRound = true;
                        chunksToSend = drained;
                        log(String.format("=== Bắt đầu Vòng %d (NACK REPAIR: chỉ phát bù %d khối được yêu cầu) ===",
                                round, chunksToSend.size()));
                    }

                    // Phát 3 gói META đầu vòng để đảm bảo Receiver nắm thông tin tệp
                    sendMetaBurst(ms, metaBytes, group, 3);

                    long roundStartNs = System.nanoTime();
                    long roundStartMs = System.currentTimeMillis();
                    int totalInRound = (chunksToSend == null) ? totalChunks : chunksToSend.size();
                    int sentInRound = 0;

                    double nsPerPacket = 1_000_000_000.0 / config.getPacketsPerSec();
                    long nextSendNs = System.nanoTime();
                    long lastUiUpdateMs = roundStartMs;

                    for (int i = 0; i < totalInRound && running.get(); i++) {
                        int chunkIndex = (chunksToSend == null) ? i : chunksToSend.get(i);

                        // Phát xen kẽ gói META định kỳ để máy vào giữa chừng tự bắt được
                        if (i > 0 && i % ProtocolConfig.META_REPEAT_INTERVAL_CHUNKS == 0) {
                            DatagramPacket mp = new DatagramPacket(metaBytes, metaBytes.length,
                                    group, config.getMulticastPort());
                            ms.send(mp);
                        }

                        long offset = (long) chunkIndex * chunkSize;
                        raf.seek(offset);
                        int expectedLen = (int) Math.min(chunkSize, fileSize - offset);
                        int readLen = raf.read(chunkBuf, 0, expectedLen);
                        if (readLen <= 0) continue;

                        byte[] packetBytes = PacketCodec.encodeData(
                                config.getMagic(), activeFileId, chunkIndex, totalChunks,
                                round, chunkBuf, readLen);
                        DatagramPacket dp = new DatagramPacket(packetBytes, packetBytes.length,
                                group, config.getMulticastPort());
                        ms.send(dp);

                        sentInRound++;
                        totalDataSent++;
                        if (isRepairRound) totalRepairSent++;

                        // Điều tốc chính xác theo gói/giây (pacing)
                        nextSendNs += (long) nsPerPacket;
                        long nowNs = System.nanoTime();
                        long waitNs = nextSendNs - nowNs;
                        if (waitNs > 1_500_000L) { // > 1.5ms thì sleep để giảm tải CPU
                            try {
                                Thread.sleep(waitNs / 1_000_000L, (int) (waitNs % 1_000_000L));
                            } catch (InterruptedException e) {
                                break;
                            }
                        } else if (waitNs > 0) {
                            while (System.nanoTime() < nextSendNs && running.get()) {
                                Thread.onSpinWait();
                            }
                        } else if (waitNs < -50_000_000L) {
                            // Nếu bị trễ quá 50ms thì reset mốc để tránh burst quá lớn
                            nextSendNs = nowNs;
                        }

                        long nowMs = System.currentTimeMillis();
                        if (nowMs - lastUiUpdateMs >= 200 || sentInRound == totalInRound) {
                            lastUiUpdateMs = nowMs;
                            double sec = Math.max(0.001, (System.nanoTime() - roundStartNs) / 1e9);
                            double actualPps = sentInRound / sec;
                            if (listener != null) {
                                listener.onProgress(round, sentInRound, totalInRound,
                                        totalDataSent, actualPps, totalNackChunksRequested.get(), isRepairRound);
                            }
                        }
                    }

                    long roundDurationMs = Math.max(1, System.currentTimeMillis() - roundStartMs);
                    double roundPps = sentInRound * 1000.0 / roundDurationMs;
                    log(String.format("Hoàn tất Vòng %d (%s): %d gói trong %d ms (%.1f gói/giây)",
                            round, isRepairRound ? "NACK_REPAIR" : "CAROUSEL",
                            sentInRound, roundDurationMs, roundPps));

                    // Gửi END_ROUND 3 lần ở cuối vòng
                    sendEndRoundBurst(ms, activeFileId, round, group);

                    // Nếu bật NACK, chờ cửa sổ gom NACK (nackWindowMs) để các Receiver gửi về sau random backoff
                    if (config.isNackEnabled() && running.get() && round < config.getMaxRounds()) {
                        log(String.format("Đang chờ gom NACK từ các máy nhận trong %d ms...", config.getNackWindowMs()));
                        sleepQuietly(config.getNackWindowMs());
                    }

                    csv.printf("%d,%s,%d,%d,%.2f,%d,%d%n",
                            round, isRepairRound ? "NACK_REPAIR" : "CAROUSEL",
                            sentInRound, roundDurationMs, roundPps,
                            totalNackPackets.get(), pendingNackChunks.size());
                    csv.flush();
                }
            }
        } catch (Exception e) {
            log("LỖI Sender: " + e.getMessage());
        } finally {
            running.set(false);
            if (nackSocket != null && !nackSocket.isClosed()) {
                nackSocket.close();
            }
            long elapsedMs = Math.max(1, System.currentTimeMillis() - startAllMs);
            double avgMbps = (totalDataSent * (double) config.getChunkSize() * 8.0) / (elapsedMs * 1000.0);
            SendSummary summary = new SendSummary(
                    file.getName(), file.length(), totalChunks, sha256Hex,
                    roundsExecuted, totalDataSent, totalRepairSent,
                    elapsedMs, avgMbps, config.isNackEnabled(), config.getPacketsPerSec(), csvPath);
            log(String.format("KẾT THÚC PHÁT | Tổng vòng=%d | Tổng gói DATA=%d (phát bù=%d) | Thời gian=%d ms | Log=%s",
                    roundsExecuted, totalDataSent, totalRepairSent, elapsedMs, csvPath));
            if (listener != null) {
                listener.onFinished(summary);
            }
        }
    }

    private void startNackListener(int totalChunks) {
        nackThread = new Thread(() -> {
            try {
                nackSocket = new DatagramSocket(config.getUnicastPort());
                nackSocket.setSoTimeout(300);
                nackSocket.setReceiveBufferSize(ProtocolConfig.SOCKET_BUFFER_BYTES);
                byte[] buf = new byte[ProtocolConfig.MAX_UDP_PACKET_SIZE];
                log("Luồng NACK Unicast đang lắng nghe trên UDP cổng " + config.getUnicastPort());

                while (running.get()) {
                    DatagramPacket dp = new DatagramPacket(buf, buf.length);
                    try {
                        nackSocket.receive(dp);
                    } catch (SocketTimeoutException ste) {
                        continue;
                    } catch (IOException ioe) {
                        if (!running.get()) break;
                        continue;
                    }

                    if (!PacketCodec.hasValidMagic(dp.getData(), dp.getLength(), config.getMagic())) {
                        log(String.format("CẢNH BÁO [NACK]: Loại gói sai định danh %s từ %s:%d",
                                PacketCodec.extractMagicDisplay(dp.getData(), dp.getLength()),
                                dp.getAddress().getHostAddress(), dp.getPort()));
                        continue;
                    }
                    if (PacketCodec.getPacketType(dp.getData()) != ProtocolConfig.TYPE_NACK) {
                        continue;
                    }

                    PacketCodec.NackPacket nack = PacketCodec.decodeNack(dp.getData(), dp.getLength());
                    if (nack.fileId != activeFileId) continue;

                    totalNackPackets.incrementAndGet();
                    int addedCount = 0;
                    synchronized (pendingNackChunks) {
                        for (PacketCodec.ChunkRange r : nack.ranges) {
                            int start = Math.max(0, r.start);
                            int end = Math.min(totalChunks - 1, r.end);
                            for (int idx = start; idx <= end; idx++) {
                                if (pendingNackChunks.add(idx)) {
                                    addedCount++;
                                }
                            }
                        }
                    }
                    totalNackChunksRequested.addAndGet(addedCount);
                    log(String.format("Nhận NACK từ %s (rxId=%d): %d dải → gộp thêm %d khối mới (tổng hàng đợi bù: %d khối)",
                            dp.getAddress().getHostAddress(), nack.receiverId,
                            nack.ranges.size(), addedCount, pendingNackChunks.size()));
                }
            } catch (Exception e) {
                if (running.get()) {
                    log("LỖI luồng NACK listener: " + e.getMessage());
                }
            } finally {
                if (nackSocket != null && !nackSocket.isClosed()) {
                    nackSocket.close();
                }
            }
        }, "NackListenerThread");
        nackThread.setDaemon(true);
        nackThread.start();
    }

    private void sendMetaBurst(MulticastSocket ms, byte[] metaBytes, InetAddress group, int count) throws IOException {
        for (int i = 0; i < count; i++) {
            ms.send(new DatagramPacket(metaBytes, metaBytes.length, group, config.getMulticastPort()));
            sleepQuietly(10);
        }
    }

    private void sendEndRoundBurst(MulticastSocket ms, int fileId, int round, InetAddress group) throws IOException {
        byte[] endBytes = PacketCodec.encodeEndRound(config.getMagic(), fileId, round, config.getNackWindowMs());
        for (int i = 0; i < 3; i++) {
            ms.send(new DatagramPacket(endBytes, endBytes.length, group, config.getMulticastPort()));
            sleepQuietly(15);
        }
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
