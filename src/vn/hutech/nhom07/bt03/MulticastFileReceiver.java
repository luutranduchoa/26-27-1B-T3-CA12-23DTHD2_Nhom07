package vn.hutech.nhom07.bt03;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bên nhận tệp qua UDP Multicast (BT03 - Nhóm 07).
 * Hỗ trợ:
 * - Tham gia nhóm multicast trên NetworkInterface được chọn (joinGroup / leaveGroup).
 * - Loại bỏ và ghi log mọi gói sai định danh M071 vào logs/invalid_packets.log.
 * - Ghi khối vào đúng vị trí bằng RandomAccessFile, hỗ trợ tham gia giữa chừng (late joiner).
 * - Hiển thị tiến độ (%), số khối còn thiếu, số gói trùng, tỉ lệ mất gói ước tính.
 * - Gửi NACK dạng dải [start, end] qua UDP unicast có thời gian chờ ngẫu nhiên (random backoff).
 * - Kiểm tra mã băm SHA-256 khi nhận đủ 100% khối và lưu log CSV vào thư mục logs/.
 */
public class MulticastFileReceiver {

    public interface Listener {
        void onLog(String message);
        void onStats(ReceiverStats stats);
        void onCompleted(ReceiverStats finalStats, File savedFile, boolean sha256Match);
    }

    public static class ReceiverStats {
        public final String fileName;
        public final long fileSize;
        public final int receivedChunks;
        public final int totalChunks;
        public final int missingChunks;
        public final long duplicatePackets;
        public final long invalidPackets;
        public final long nackPacketsSent;
        public final int maxRoundSeen;
        public final long elapsedMs;
        public final double estimatedRound1LossPercent;
        public final boolean sha256Verified;
        public final boolean sha256Matched;
        public final String expectedSha256;
        public final String actualSha256;
        public final String csvLogPath;

        public ReceiverStats(String fileName, long fileSize, int receivedChunks, int totalChunks,
                             long duplicatePackets, long invalidPackets, long nackPacketsSent,
                             int maxRoundSeen, long elapsedMs, double estimatedRound1LossPercent,
                             boolean sha256Verified, boolean sha256Matched,
                             String expectedSha256, String actualSha256, String csvLogPath) {
            this.fileName = fileName;
            this.fileSize = fileSize;
            this.receivedChunks = receivedChunks;
            this.totalChunks = totalChunks;
            this.missingChunks = Math.max(0, totalChunks - receivedChunks);
            this.duplicatePackets = duplicatePackets;
            this.invalidPackets = invalidPackets;
            this.nackPacketsSent = nackPacketsSent;
            this.maxRoundSeen = maxRoundSeen;
            this.elapsedMs = elapsedMs;
            this.estimatedRound1LossPercent = estimatedRound1LossPercent;
            this.sha256Verified = sha256Verified;
            this.sha256Matched = sha256Matched;
            this.expectedSha256 = expectedSha256;
            this.actualSha256 = actualSha256;
            this.csvLogPath = csvLogPath;
        }

        public double getProgressPercent() {
            return totalChunks <= 0 ? 0.0 : (receivedChunks * 100.0 / totalChunks);
        }
    }

    private final ProtocolConfig config;
    private final NetworkInterface networkInterface;
    private final File outputDir;
    private final Listener listener;
    private final int receiverId = new Random().nextInt(900000) + 100000;
    private final AtomicBoolean running = new AtomicBoolean(false);
    // Chỉ dùng để thử nghiệm cơ chế khôi phục NACK khi không dùng clumsy (mặc định = 0)
    private volatile double simulatedAppDropPercent = 0.0;

    private Thread receiveThread;
    private MulticastSocket multicastSocket;
    private ScheduledExecutorService nackScheduler;

    public MulticastFileReceiver(ProtocolConfig config, NetworkInterface networkInterface,
                                 File outputDir, Listener listener) {
        this.config = config;
        this.networkInterface = networkInterface;
        this.outputDir = outputDir;
        this.listener = listener;
    }

    public void setSimulatedAppDropPercent(double percent) {
        this.simulatedAppDropPercent = Math.max(0.0, Math.min(90.0, percent));
    }

    public void start() {
        if (!running.compareAndSet(false, true)) return;
        receiveThread = new Thread(this::runReceiver, "MulticastReceiverThread-" + receiverId);
        receiveThread.start();
    }

    public void stop() {
        running.set(false);
        if (multicastSocket != null && !multicastSocket.isClosed()) {
            multicastSocket.close();
        }
        if (nackScheduler != null) {
            nackScheduler.shutdownNow();
        }
        if (receiveThread != null) {
            receiveThread.interrupt();
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    public void join() throws InterruptedException {
        if (receiveThread != null) {
            receiveThread.join();
        }
    }

    private void log(String msg) {
        if (listener != null) {
            listener.onLog("[" + NetworkUtils.nowTimestamp() + "] [RX-" + receiverId + "] " + msg);
        }
    }

    private void logInvalidPacket(InetAddress src, int port, byte[] buf, int len) {
        String magicInfo = PacketCodec.extractMagicDisplay(buf, len);
        String line = String.format("%s | INVALID_MAGIC | src=%s:%d | len=%d | header=%s | expected=%s",
                NetworkUtils.nowTimestamp(), src.getHostAddress(), port, len, magicInfo, config.getMagic());
        log("LOẠI GÓI SAI ĐỊNH DANH: " + line);

        File logsDir = new File("logs");
        if (!logsDir.exists()) logsDir.mkdirs();
        try (PrintWriter pw = new PrintWriter(new FileWriter(new File(logsDir, "invalid_packets.log"), true))) {
            pw.println(line);
        } catch (IOException ignored) {
        }
    }

    private void runReceiver() {
        if (!outputDir.exists()) outputDir.mkdirs();
        File logsDir = new File("logs");
        if (!logsDir.exists()) logsDir.mkdirs();
        String csvPath = "logs/receiver_multicast_" + receiverId + "_" + NetworkUtils.fileTimestamp() + ".csv";

        nackScheduler = Executors.newSingleThreadScheduledExecutor();
        Random rng = new Random();

        InetAddress groupAddr = null;
        InetSocketAddress groupSockAddr = null;
        RandomAccessFile raf = null;

        try (PrintWriter csv = new PrintWriter(new FileWriter(csvPath))) {
            csv.println("elapsed_ms,round,received_chunks,total_chunks,missing_chunks,progress_pct,duplicate_pkts,invalid_pkts,nack_sent");

            groupAddr = InetAddress.getByName(config.getMulticastIp());
            groupSockAddr = new InetSocketAddress(groupAddr, config.getMulticastPort());

            multicastSocket = new MulticastSocket(config.getMulticastPort());
            multicastSocket.setReuseAddress(true);
            multicastSocket.setReceiveBufferSize(ProtocolConfig.SOCKET_BUFFER_BYTES);
            multicastSocket.setSoTimeout(500);

            NetworkInterface effectiveNic = (networkInterface != null)
                    ? networkInterface
                    : NetworkUtils.findInterface("auto");
            if (effectiveNic != null) {
                multicastSocket.joinGroup(groupSockAddr, effectiveNic);
                log(String.format("Đã tham gia nhóm %s:%d trên card %s (%s) | magic=%s | NACK=%s",
                        config.getMulticastIp(), config.getMulticastPort(),
                        effectiveNic.getName(), NetworkUtils.getFirstIPv4(effectiveNic),
                        config.getMagic(), config.isNackEnabled() ? "BẬT" : "TẮT"));
            } else {
                throw new IOException("Không tìm thấy card mạng hỗ trợ Multicast!");
            }

            PacketCodec.MetaPacket meta = null;
            InetAddress senderIp = null;
            File targetFile = null;
            BitSet received = null;
            int receivedCount = 0;
            long duplicatePackets = 0;
            long invalidPackets = 0;
            long nackPacketsSent = 0;
            int maxRoundSeen = 0;
            int lastEndRoundHandled = 0;
            int round1UniqueCount = 0;
            int round1MaxIndex = -1;
            int round1MinIndex = Integer.MAX_VALUE;
            long transferStartMs = 0;
            long lastUiUpdateMs = 0;
            long lastPacketMs = System.currentTimeMillis();

            byte[] buf = new byte[ProtocolConfig.MAX_UDP_PACKET_SIZE];

            while (running.get()) {
                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                try {
                    multicastSocket.receive(dp);
                } catch (SocketTimeoutException ste) {
                    // Nếu đang nhận dở mà quá 2 giây không nhận thêm gói (vd END_ROUND bị mất), chủ động gửi NACK
                    if (config.isNackEnabled() && meta != null && senderIp != null
                            && receivedCount < meta.totalChunks
                            && System.currentTimeMillis() - lastPacketMs > 2000) {
                        lastPacketMs = System.currentTimeMillis();
                        nackPacketsSent += sendNackNow(meta, senderIp, received);
                    }
                    continue;
                } catch (IOException ioe) {
                    if (!running.get()) break;
                    throw ioe;
                }

                lastPacketMs = System.currentTimeMillis();

                // Kiểm tra 4 byte định danh nhóm M071
                if (!PacketCodec.hasValidMagic(dp.getData(), dp.getLength(), config.getMagic())) {
                    invalidPackets++;
                    logInvalidPacket(dp.getAddress(), dp.getPort(), dp.getData(), dp.getLength());
                    if (meta != null) {
                        notifyStats(meta, receivedCount, duplicatePackets, invalidPackets,
                                nackPacketsSent, maxRoundSeen, transferStartMs,
                                round1UniqueCount, round1MinIndex, round1MaxIndex,
                                false, false, "", csvPath);
                    }
                    continue;
                }

                byte type = PacketCodec.getPacketType(dp.getData());

                if (type == ProtocolConfig.TYPE_META) {
                    PacketCodec.MetaPacket incoming = PacketCodec.decodeMeta(dp.getData(), dp.getLength());
                    if (meta == null) {
                        meta = incoming;
                        senderIp = dp.getAddress();
                        transferStartMs = System.currentTimeMillis();
                        received = new BitSet(meta.totalChunks);
                        targetFile = new File(outputDir, meta.fileName);
                        raf = new RandomAccessFile(targetFile, "rw");
                        raf.setLength(meta.fileSize);

                        log(String.format("Nhận META từ %s | Tệp: %s (%s, %d khối) | SHA-256: %s",
                                senderIp.getHostAddress(), meta.fileName,
                                NetworkUtils.formatBytes(meta.fileSize), meta.totalChunks,
                                NetworkUtils.toHex(meta.sha256)));
                    }
                } else if (type == ProtocolConfig.TYPE_DATA) {
                    if (meta == null) {
                        // Chưa nhận được META (ví dụ vừa vào giữa chừng), chờ gói META định kỳ
                        continue;
                    }
                    // Tùy chọn giả lập mất gói trong ứng dụng (chỉ dùng thử cơ chế khôi phục NACK)
                    if (simulatedAppDropPercent > 0.0 && (rng.nextDouble() * 100.0 < simulatedAppDropPercent)) {
                        continue;
                    }

                    PacketCodec.DataPacket dataPkt = PacketCodec.decodeData(dp.getData(), dp.getLength());
                    if (dataPkt.fileId != meta.fileId) continue;
                    if (dataPkt.chunkIndex < 0 || dataPkt.chunkIndex >= meta.totalChunks) continue;

                    if (dataPkt.roundNumber > maxRoundSeen) {
                        maxRoundSeen = dataPkt.roundNumber;
                    }

                    if (!received.get(dataPkt.chunkIndex)) {
                        long offset = (long) dataPkt.chunkIndex * meta.chunkSize;
                        raf.seek(offset);
                        raf.write(dataPkt.data);
                        received.set(dataPkt.chunkIndex);
                        receivedCount++;

                        if (dataPkt.roundNumber == 1) {
                            round1UniqueCount++;
                            if (dataPkt.chunkIndex > round1MaxIndex) round1MaxIndex = dataPkt.chunkIndex;
                            if (dataPkt.chunkIndex < round1MinIndex) round1MinIndex = dataPkt.chunkIndex;
                        }
                    } else {
                        duplicatePackets++;
                    }

                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastUiUpdateMs >= 250 || receivedCount == meta.totalChunks) {
                        lastUiUpdateMs = nowMs;
                        long elapsed = Math.max(1, nowMs - transferStartMs);
                        csv.printf("%d,%d,%d,%d,%d,%.2f,%d,%d,%d%n",
                                elapsed, maxRoundSeen, receivedCount, meta.totalChunks,
                                meta.totalChunks - receivedCount,
                                receivedCount * 100.0 / meta.totalChunks,
                                duplicatePackets, invalidPackets, nackPacketsSent);
                        csv.flush();
                        notifyStats(meta, receivedCount, duplicatePackets, invalidPackets,
                                nackPacketsSent, maxRoundSeen, transferStartMs,
                                round1UniqueCount, round1MinIndex, round1MaxIndex,
                                false, false, "", csvPath);
                    }

                    // Kiểm tra hoàn thành 100%
                    if (receivedCount == meta.totalChunks) {
                        raf.close();
                        raf = null;
                        long totalElapsed = Math.max(1, System.currentTimeMillis() - transferStartMs);
                        log("Đã nhận đủ 100% khối (" + meta.totalChunks + "/" + meta.totalChunks + "). Đang kiểm tra SHA-256...");

                        byte[] actualSha = NetworkUtils.computeSha256(targetFile);
                        boolean match = Arrays.equals(meta.sha256, actualSha);
                        String expectedHex = NetworkUtils.toHex(meta.sha256);
                        String actualHex = NetworkUtils.toHex(actualSha);

                        log(match
                                ? "SHA-256 KHỚP 100%! Tệp toàn vẹn: " + targetFile.getAbsolutePath()
                                : "CẢNH BÁO: SHA-256 KHÔNG KHỚP! Expected=" + expectedHex + " | Actual=" + actualHex);
                        log(String.format("Hoàn thành trong %d ms | Vòng=%d | Trùng=%d | Sai định danh=%d | NACK gửi=%d | Log=%s",
                                totalElapsed, maxRoundSeen, duplicatePackets, invalidPackets, nackPacketsSent, csvPath));

                        ReceiverStats finalStats = buildStats(meta, receivedCount, duplicatePackets,
                                invalidPackets, nackPacketsSent, maxRoundSeen, totalElapsed,
                                round1UniqueCount, round1MinIndex, round1MaxIndex,
                                true, match, actualHex, csvPath);
                        if (listener != null) {
                            listener.onStats(finalStats);
                            listener.onCompleted(finalStats, targetFile, match);
                        }
                        break;
                    }
                } else if (type == ProtocolConfig.TYPE_END_ROUND) {
                    if (meta == null || senderIp == null) continue;
                    PacketCodec.EndRoundPacket endPkt = PacketCodec.decodeEndRound(dp.getData(), dp.getLength());
                    if (endPkt.fileId != meta.fileId) continue;

                    // Chỉ xử lý 1 lần cho mỗi số vòng (vì Sender gửi 3 gói END_ROUND dự phòng)
                    if (endPkt.roundNumber <= lastEndRoundHandled) continue;
                    lastEndRoundHandled = endPkt.roundNumber;

                    if (config.isNackEnabled() && receivedCount < meta.totalChunks) {
                        // Chờ ngẫu nhiên (random backoff) 50 .. (nackWindowMs - 100) ms để tránh bão NACK
                        int maxDelay = Math.max(100, endPkt.nackWindowMs - 120);
                        int backoffMs = 50 + rng.nextInt(Math.max(1, maxDelay - 50));
                        final PacketCodec.MetaPacket metaRef = meta;
                        final InetAddress senderRef = senderIp;
                        final BitSet snapshot = (BitSet) received.clone();
                        final int missingNow = meta.totalChunks - receivedCount;

                        log(String.format("Nhận END_ROUND %d (còn thiếu %d khối) → chờ ngẫu nhiên %d ms rồi gửi NACK unicast",
                                endPkt.roundNumber, missingNow, backoffMs));

                        nackPacketsSent += countNackPacketsNeeded(snapshot, meta.totalChunks);
                        nackScheduler.schedule(() -> {
                            if (running.get()) {
                                sendNackNow(metaRef, senderRef, snapshot);
                            }
                        }, backoffMs, TimeUnit.MILLISECONDS);
                    }
                }
            }
        } catch (Exception e) {
            if (running.get()) {
                log("LỖI Receiver: " + e.getMessage());
            }
        } finally {
            running.set(false);
            if (raf != null) {
                try { raf.close(); } catch (IOException ignored) {}
            }
            if (nackScheduler != null) {
                nackScheduler.shutdownNow();
            }
            if (multicastSocket != null && !multicastSocket.isClosed()) {
                try {
                    if (groupSockAddr != null) {
                        NetworkInterface leaveNic = (networkInterface != null)
                                ? networkInterface
                                : NetworkUtils.findInterface("auto");
                        if (leaveNic != null) {
                            multicastSocket.leaveGroup(groupSockAddr, leaveNic);
                        }
                    }
                } catch (IOException ignored) {}
                multicastSocket.close();
            }
            log("Đã rời nhóm multicast và đóng socket.");
        }
    }

    private int countNackPacketsNeeded(BitSet received, int totalChunks) {
        List<PacketCodec.ChunkRange> ranges = PacketCodec.compressMissingRanges(received, totalChunks);
        return (ranges.size() + ProtocolConfig.MAX_RANGES_PER_NACK - 1) / ProtocolConfig.MAX_RANGES_PER_NACK;
    }

    private int sendNackNow(PacketCodec.MetaPacket meta, InetAddress senderIp, BitSet received) {
        List<PacketCodec.ChunkRange> allRanges = PacketCodec.compressMissingRanges(received, meta.totalChunks);
        if (allRanges.isEmpty()) return 0;

        int packetsSent = 0;
        try (DatagramSocket udp = new DatagramSocket()) {
            for (int i = 0; i < allRanges.size(); i += ProtocolConfig.MAX_RANGES_PER_NACK) {
                int end = Math.min(allRanges.size(), i + ProtocolConfig.MAX_RANGES_PER_NACK);
                List<PacketCodec.ChunkRange> batch = allRanges.subList(i, end);
                byte[] nackBytes = PacketCodec.encodeNack(config.getMagic(), meta.fileId, receiverId, batch);
                DatagramPacket dp = new DatagramPacket(nackBytes, nackBytes.length, senderIp, meta.unicastPort);
                udp.send(dp);
                packetsSent++;
            }
            String sample = allRanges.size() <= 5
                    ? allRanges.toString()
                    : allRanges.subList(0, 5) + " ... (" + allRanges.size() + " dải)";
            log(String.format("Đã gửi %d gói NACK unicast tới %s:%d | Dải thiếu: %s",
                    packetsSent, senderIp.getHostAddress(), meta.unicastPort, sample));
        } catch (IOException e) {
            log("LỖI gửi NACK unicast: " + e.getMessage());
        }
        return packetsSent;
    }

    private void notifyStats(PacketCodec.MetaPacket meta, int receivedCount,
                             long duplicatePackets, long invalidPackets, long nackPacketsSent,
                             int maxRoundSeen, long transferStartMs,
                             int round1UniqueCount, int round1MinIndex, int round1MaxIndex,
                             boolean verified, boolean matched, String actualSha, String csvPath) {
        if (listener == null) return;
        long elapsed = transferStartMs > 0 ? Math.max(1, System.currentTimeMillis() - transferStartMs) : 0;
        listener.onStats(buildStats(meta, receivedCount, duplicatePackets, invalidPackets,
                nackPacketsSent, maxRoundSeen, elapsed, round1UniqueCount,
                round1MinIndex, round1MaxIndex, verified, matched, actualSha, csvPath));
    }

    private ReceiverStats buildStats(PacketCodec.MetaPacket meta, int receivedCount,
                                     long duplicatePackets, long invalidPackets, long nackPacketsSent,
                                     int maxRoundSeen, long elapsedMs,
                                     int round1UniqueCount, int round1MinIndex, int round1MaxIndex,
                                     boolean verified, boolean matched, String actualSha, String csvPath) {
        double lossPct = 0.0;
        if (round1MaxIndex >= round1MinIndex && round1MinIndex != Integer.MAX_VALUE) {
            int span = round1MaxIndex - round1MinIndex + 1;
            lossPct = Math.max(0.0, (span - round1UniqueCount) * 100.0 / span);
        }
        return new ReceiverStats(
                meta.fileName, meta.fileSize, receivedCount, meta.totalChunks,
                duplicatePackets, invalidPackets, nackPacketsSent, maxRoundSeen,
                elapsedMs, lossPct, verified, matched,
                NetworkUtils.toHex(meta.sha256), actualSha, csvPath);
    }
}
