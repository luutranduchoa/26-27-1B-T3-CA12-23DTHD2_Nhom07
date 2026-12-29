package vn.hutech.nhom07.bt03;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Công cụ phân phối tệp tuần tự qua TCP (Yêu cầu nâng cao BT03)
 * dùng để so sánh thời gian phân phối tới 1, 2, 3 (hoặc nhiều hơn) máy nhận
 * giữa UDP Multicast và TCP gửi lần lượt từng máy.
 * Sử dụng cổng TCP 5071 (cổng unicast của Nhóm 07).
 */
public class TcpBenchmark {

    public interface LogCallback {
        void onLog(String msg);
    }

    public static class TcpClientResult {
        public final String target;
        public final long elapsedMs;
        public final double mbps;
        public final boolean sha256Ok;

        public TcpClientResult(String target, long elapsedMs, double mbps, boolean sha256Ok) {
            this.target = target;
            this.elapsedMs = elapsedMs;
            this.mbps = mbps;
            this.sha256Ok = sha256Ok;
        }
    }

    public static class TcpBatchSummary {
        public final List<TcpClientResult> results;
        public final long totalElapsedMs;
        public final String csvPath;

        public TcpBatchSummary(List<TcpClientResult> results, long totalElapsedMs, String csvPath) {
            this.results = results;
            this.totalElapsedMs = totalElapsedMs;
            this.csvPath = csvPath;
        }
    }

    /**
     * Máy nhận TCP: lắng nghe kết nối trên cổng TCP (mặc định 5071), nhận tệp và kiểm tra SHA-256.
     */
    public static class TcpReceiver {
        private final int port;
        private final File outputDir;
        private final LogCallback logCb;
        private final AtomicBoolean running = new AtomicBoolean(false);
        private ServerSocket serverSocket;
        private Thread serverThread;

        public TcpReceiver(int port, File outputDir, LogCallback logCb) {
            this.port = port;
            this.outputDir = outputDir;
            this.logCb = logCb;
        }

        private void log(String s) {
            if (logCb != null) logCb.onLog("[" + NetworkUtils.nowTimestamp() + "] [TCP-RX:" + port + "] " + s);
        }

        public void start() {
            if (!running.compareAndSet(false, true)) return;
            serverThread = new Thread(() -> {
                if (!outputDir.exists()) outputDir.mkdirs();
                try (ServerSocket ss = new ServerSocket(port)) {
                    this.serverSocket = ss;
                    log("Đang lắng nghe TCP trên cổng " + port + " (thư mục lưu: " + outputDir.getAbsolutePath() + ")");
                    while (running.get()) {
                        try (Socket client = ss.accept()) {
                            handleClient(client);
                        } catch (IOException e) {
                            if (running.get()) log("Lỗi kết nối TCP: " + e.getMessage());
                        }
                    }
                } catch (IOException e) {
                    if (running.get()) log("LỖI mở ServerSocket cổng " + port + ": " + e.getMessage());
                } finally {
                    running.set(false);
                    log("Đã dừng TCP Receiver cổng " + port);
                }
            }, "TcpReceiverThread-" + port);
            serverThread.start();
        }

        private void handleClient(Socket client) throws IOException {
            long t0 = System.currentTimeMillis();
            DataInputStream in = new DataInputStream(new BufferedInputStream(client.getInputStream(), 64 * 1024));
            DataOutputStream out = new DataOutputStream(client.getOutputStream());

            byte[] magic = new byte[4];
            in.readFully(magic);
            String magicStr = new String(magic, StandardCharsets.US_ASCII);
            if (!ProtocolConfig.DEFAULT_MAGIC.equals(magicStr)) {
                log("LOẠI kết nối TCP sai định danh: " + magicStr);
                out.writeByte(0);
                out.flush();
                return;
            }

            String fileName = in.readUTF();
            long fileSize = in.readLong();
            byte[] expectedSha = new byte[32];
            in.readFully(expectedSha);

            File outFile = new File(outputDir, "tcp_" + fileName);
            byte[] buf = new byte[64 * 1024];
            long remaining = fileSize;
            try (BufferedOutputStream fos = new BufferedOutputStream(new FileOutputStream(outFile), 64 * 1024)) {
                while (remaining > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                    if (n == -1) throw new IOException("Kết nối TCP bị ngắt sớm");
                    fos.write(buf, 0, n);
                    remaining -= n;
                }
            }

            byte[] actualSha = NetworkUtils.computeSha256(outFile);
            boolean ok = Arrays.equals(expectedSha, actualSha);
            out.writeByte(ok ? 1 : 0);
            out.flush();

            long elapsed = Math.max(1, System.currentTimeMillis() - t0);
            double mbps = (fileSize * 8.0) / (elapsed * 1000.0);
            log(String.format("Nhận xong %s (%s) từ %s trong %d ms (%.2f Mbps) | SHA-256: %s",
                    outFile.getName(), NetworkUtils.formatBytes(fileSize),
                    client.getInetAddress().getHostAddress(), elapsed, mbps, ok ? "KHỚP" : "SAI"));
        }

        public void stop() {
            running.set(false);
            if (serverSocket != null && !serverSocket.isClosed()) {
                try { serverSocket.close(); } catch (IOException ignored) {}
            }
        }
    }

    /**
     * Máy gửi TCP: gửi tệp tuần tự tới danh sách các máy nhận (mỗi mục dạng "IP:port" hoặc "IP").
     */
    public static TcpBatchSummary sendSequentially(File file, List<String> targets, int defaultPort,
                                                   LogCallback logCb) throws IOException {
        File logsDir = new File("logs");
        if (!logsDir.exists()) logsDir.mkdirs();
        String csvPath = "logs/tcp_benchmark_" + NetworkUtils.fileTimestamp() + ".csv";

        byte[] sha256 = NetworkUtils.computeSha256(file);
        long fileSize = file.length();
        List<TcpClientResult> results = new ArrayList<>();

        long batchStart = System.currentTimeMillis();
        try (PrintWriter csv = new PrintWriter(new FileWriter(csvPath))) {
            csv.println("receiver_index,target,file_size_bytes,elapsed_ms,cumulative_ms,throughput_mbps,sha256_ok");

            int idx = 0;
            for (String rawTarget : targets) {
                String t = rawTarget.trim();
                if (t.isEmpty()) continue;
                idx++;
                String host = t;
                int port = defaultPort;
                if (t.contains(":")) {
                    String[] parts = t.split(":");
                    host = parts[0].trim();
                    port = Integer.parseInt(parts[1].trim());
                }

                if (logCb != null) {
                    logCb.onLog("[" + NetworkUtils.nowTimestamp() + "] [TCP-TX] Đang gửi tới máy #" + idx + " (" + host + ":" + port + ")...");
                }

                long t0 = System.currentTimeMillis();
                boolean ok;
                try (Socket sock = new Socket(host, port);
                     DataOutputStream out = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream(), 64 * 1024));
                     DataInputStream in = new DataInputStream(sock.getInputStream());
                     BufferedInputStream fis = new BufferedInputStream(new FileInputStream(file), 64 * 1024)) {

                    out.write(ProtocolConfig.DEFAULT_MAGIC.getBytes(StandardCharsets.US_ASCII));
                    out.writeUTF(file.getName());
                    out.writeLong(fileSize);
                    out.write(sha256);

                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = fis.read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                    out.flush();
                    ok = (in.readByte() == 1);
                }

                long elapsed = Math.max(1, System.currentTimeMillis() - t0);
                long cumulative = Math.max(1, System.currentTimeMillis() - batchStart);
                double mbps = (fileSize * 8.0) / (elapsed * 1000.0);
                results.add(new TcpClientResult(host + ":" + port, elapsed, mbps, ok));

                csv.printf("%d,%s:%d,%d,%d,%d,%.2f,%s%n",
                        idx, host, port, fileSize, elapsed, cumulative, mbps, ok ? "PASS" : "FAIL");
                csv.flush();

                if (logCb != null) {
                    logCb.onLog(String.format("[%s] [TCP-TX] Xong máy #%d (%s:%d): %d ms (tổng cộng dồn %d ms) | %.2f Mbps | SHA-256: %s",
                            NetworkUtils.nowTimestamp(), idx, host, port, elapsed, cumulative, mbps, ok ? "KHỚP" : "SAI"));
                }
            }
        }

        long totalElapsed = Math.max(1, System.currentTimeMillis() - batchStart);
        if (logCb != null) {
            logCb.onLog(String.format("[%s] [TCP-TX] HOÀN TẤT gửi TCP tới %d máy | Tổng thời gian = %d ms | Log = %s",
                    NetworkUtils.nowTimestamp(), results.size(), totalElapsed, csvPath));
        }
        return new TcpBatchSummary(results, totalElapsed, csvPath);
    }
}
