package vn.hutech.nhom07.bt03;

/**
 * Cấu hình tham số riêng của Nhóm 07 cho Bài 08 - BT03 (Phân phối tệp đồng thời qua Multicast).
 * Tất cả tham số đều có thể thay đổi linh hoạt qua GUI hoặc CLI khi kiểm thử / bảo vệ tại lớp.
 */
public class ProtocolConfig {
    // Tham số mặc định bắt buộc của Nhóm 07
    public static final String GROUP_CODE = "07";
    public static final String DEFAULT_MAGIC = "M071"; // "M" + mã nhóm 2 chữ số + phiên bản 1
    public static final String DEFAULT_MULTICAST_IP = "239.255.7.1";
    public static final int DEFAULT_MULTICAST_PORT = 5070; // 5000 + 10 * 7
    public static final int DEFAULT_UNICAST_PORT = 5071;   // cổng multicast + 1
    public static final int DEFAULT_TTL = 1;               // TTL mặc định = 1 (trong LAN)
    public static final int DEFAULT_CHUNK_SIZE = 1024;     // tối đa 1024 byte theo đề BT03
    public static final int DEFAULT_LOSS_RATE_PERCENT = 10; // 5% * ((7 mod 3) + 1) = 10%

    // Mã loại gói tin (1 byte)
    public static final byte TYPE_META = 1;
    public static final byte TYPE_DATA = 2;
    public static final byte TYPE_END_ROUND = 3;
    public static final byte TYPE_NACK = 4;

    // Giới hạn kỹ thuật
    public static final int MAX_UDP_PACKET_SIZE = 1500;
    public static final int MAX_RANGES_PER_NACK = 150;     // 15 + 150*8 = 1215 byte < MTU
    public static final int META_REPEAT_INTERVAL_CHUNKS = 250; // phát lại META mỗi 250 gói DATA
    public static final int DEFAULT_NACK_WINDOW_MS = 600;  // cửa sổ gom NACK mặc định (ms)
    public static final int SOCKET_BUFFER_BYTES = 4 * 1024 * 1024; // 4 MB SO_RCVBUF/SO_SNDBUF

    private String magic = DEFAULT_MAGIC;
    private String multicastIp = DEFAULT_MULTICAST_IP;
    private int multicastPort = DEFAULT_MULTICAST_PORT;
    private int unicastPort = DEFAULT_UNICAST_PORT;
    private int ttl = DEFAULT_TTL;
    private int chunkSize = DEFAULT_CHUNK_SIZE;
    private int packetsPerSec = 2000;
    private int maxRounds = 10;
    private boolean nackEnabled = true;
    private int nackWindowMs = DEFAULT_NACK_WINDOW_MS;

    public String getMagic() { return magic; }
    public void setMagic(String magic) {
        if (magic == null || magic.length() != 4) {
            throw new IllegalArgumentException("Mã định danh phải gồm đúng 4 ký tự ASCII (VD: M071)");
        }
        this.magic = magic;
    }

    public String getMulticastIp() { return multicastIp; }
    public void setMulticastIp(String multicastIp) { this.multicastIp = multicastIp; }

    public int getMulticastPort() { return multicastPort; }
    public void setMulticastPort(int multicastPort) { this.multicastPort = multicastPort; }

    public int getUnicastPort() { return unicastPort; }
    public void setUnicastPort(int unicastPort) { this.unicastPort = unicastPort; }

    public int getTtl() { return ttl; }
    public void setTtl(int ttl) { this.ttl = ttl; }

    public int getChunkSize() { return chunkSize; }
    public void setChunkSize(int chunkSize) {
        if (chunkSize < 64 || chunkSize > 1024) {
            throw new IllegalArgumentException("Kích thước khối phải nằm trong [64, 1024] byte");
        }
        this.chunkSize = chunkSize;
    }

    public int getPacketsPerSec() { return packetsPerSec; }
    public void setPacketsPerSec(int packetsPerSec) {
        this.packetsPerSec = Math.max(10, packetsPerSec);
    }

    public int getMaxRounds() { return maxRounds; }
    public void setMaxRounds(int maxRounds) {
        this.maxRounds = Math.max(1, maxRounds);
    }

    public boolean isNackEnabled() { return nackEnabled; }
    public void setNackEnabled(boolean nackEnabled) { this.nackEnabled = nackEnabled; }

    public int getNackWindowMs() { return nackWindowMs; }
    public void setNackWindowMs(int nackWindowMs) {
        this.nackWindowMs = Math.max(200, nackWindowMs);
    }
}
