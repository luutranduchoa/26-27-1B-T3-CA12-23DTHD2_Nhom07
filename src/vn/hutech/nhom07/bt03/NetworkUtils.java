package vn.hutech.nhom07.bt03;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Tiện ích mạng (liệt kê NetworkInterface hỗ trợ multicast), băm SHA-256 và định dạng chuỗi.
 */
public class NetworkUtils {
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final DateTimeFormatter FILE_TS_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    /**
     * Đại diện một giao diện mạng hiển thị trong ComboBox hoặc CLI.
     */
    public static class InterfaceItem {
        public final NetworkInterface networkInterface;
        public final String ipv4;

        public InterfaceItem(NetworkInterface ni, String ipv4) {
            this.networkInterface = ni;
            this.ipv4 = ipv4;
        }

        @Override
        public String toString() {
            return String.format("%s (%s) - %s",
                    networkInterface.getName(),
                    ipv4 != null ? ipv4 : "No IPv4",
                    networkInterface.getDisplayName());
        }
    }

    /**
     * Liệt kê các card mạng đang bật và hỗ trợ Multicast (ưu tiên có IPv4 và không phải loopback).
     * Nếu includeLoopback = true, bổ sung cả loopback để phục vụ kiểm thử nội bộ trên 1 máy.
     */
    public static List<InterfaceItem> listMulticastInterfaces(boolean includeLoopback) throws SocketException {
        List<InterfaceItem> result = new ArrayList<>();
        for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!ni.isUp() || !ni.supportsMulticast()) {
                continue;
            }
            if (!includeLoopback && ni.isLoopback()) {
                continue;
            }
            String ipv4 = getFirstIPv4(ni);
            if (ipv4 != null) {
                result.add(new InterfaceItem(ni, ipv4));
            }
        }
        return result;
    }

    /**
     * Tìm NetworkInterface theo tên (vd: wlan0, eth0) hoặc địa chỉ IPv4 (vd: 192.168.1.10).
     */
    public static NetworkInterface findInterface(String nameOrIp) throws SocketException {
        if (nameOrIp == null || nameOrIp.isBlank() || "auto".equalsIgnoreCase(nameOrIp)) {
            List<InterfaceItem> items = listMulticastInterfaces(false);
            if (!items.isEmpty()) {
                return items.get(0).networkInterface;
            }
            items = listMulticastInterfaces(true);
            return items.isEmpty() ? null : items.get(0).networkInterface;
        }
        for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!ni.isUp() || !ni.supportsMulticast()) continue;
            if (ni.getName().equalsIgnoreCase(nameOrIp)) {
                return ni;
            }
            String ipv4 = getFirstIPv4(ni);
            if (nameOrIp.equals(ipv4)) {
                return ni;
            }
        }
        return null;
    }

    public static String getFirstIPv4(NetworkInterface ni) {
        for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
            if (addr instanceof Inet4Address) {
                return addr.getHostAddress();
            }
        }
        return null;
    }

    public static byte[] computeSha256(File file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            try (FileInputStream fis = new FileInputStream(file)) {
                int n;
                while ((n = fis.read(buf)) != -1) {
                    md.update(buf, 0, n);
                }
            }
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Không tìm thấy thuật toán SHA-256", e);
        }
    }

    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format("%.2f KB", kb);
        double mb = kb / 1024.0;
        return String.format("%.2f MB", mb);
    }

    public static String nowTimestamp() {
        return LocalDateTime.now().format(TS_FMT);
    }

    public static String fileTimestamp() {
        return LocalDateTime.now().format(FILE_TS_FMT);
    }

    public static String getLocalHostInfo() {
        try {
            InetAddress local = InetAddress.getLocalHost();
            return local.getHostName() + " / " + local.getHostAddress();
        } catch (Exception e) {
            return "unknown";
        }
    }
}
