package vn.hutech.nhom07.bt03;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.Random;

/**
 * Các công cụ hỗ trợ kiểm thử cho BT03 - Nhóm 07:
 * 1. Tạo tệp kiểm thử dung lượng >= 20 MB với dữ liệu ngẫu nhiên xác định (reproducible) và in SHA-256.
 * 2. Gửi các gói tin sai định danh (vd: M991, FAKE) vào nhóm 239.255.7.1:5070 để kiểm thử kịch bản lỗi.
 */
public class TestTools {

    /**
     * Tạo tệp mẫu kiểm thử dung lượng sizeMB (mặc định 20 MB theo yêu cầu đề BT03).
     */
    public static String generateTestFile(File targetFile, int sizeMB) throws IOException {
        if (targetFile.getParentFile() != null && !targetFile.getParentFile().exists()) {
            targetFile.getParentFile().mkdirs();
        }
        long totalBytes = (long) sizeMB * 1024L * 1024L;
        Random rng = new Random(20260703L); // seed cố định để dễ lặp lại kiểm thử
        byte[] buf = new byte[64 * 1024];
        try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(targetFile), 64 * 1024)) {
            long written = 0;
            while (written < totalBytes) {
                rng.nextBytes(buf);
                int toWrite = (int) Math.min(buf.length, totalBytes - written);
                bos.write(buf, 0, toWrite);
                written += toWrite;
            }
        }
        return NetworkUtils.toHex(NetworkUtils.computeSha256(targetFile));
    }

    /**
     * Gửi count gói tin có mã định danh sai (vd: M991) vào nhóm multicast của Nhóm 07
     * để kiểm chứng Receiver tự động loại bỏ và ghi vào logs/invalid_packets.log.
     */
    public static void sendInvalidMagicPackets(String multicastIp, int port, NetworkInterface nif,
                                               String wrongMagic, int count) throws IOException {
        InetAddress group = InetAddress.getByName(multicastIp);
        try (MulticastSocket ms = new MulticastSocket()) {
            if (nif != null) ms.setNetworkInterface(nif);
            ms.setTimeToLive(1);
            for (int i = 1; i <= count; i++) {
                String payload = wrongMagic + "|GOI_SAI_DINH_DANH_TEST_" + i;
                byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
                DatagramPacket dp = new DatagramPacket(bytes, bytes.length, group, port);
                ms.send(dp);
                try { Thread.sleep(50); } catch (InterruptedException ignored) {}
            }
        }
    }
}
