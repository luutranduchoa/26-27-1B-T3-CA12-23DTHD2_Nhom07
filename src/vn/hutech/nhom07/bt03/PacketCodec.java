package vn.hutech.nhom07.bt03;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * Đóng gói và giải mã các gói tin nhị phân Big-Endian theo thiết kế trong PROTOCOL.md.
 * Mọi gói đều bắt đầu bằng 4 byte định danh nhóm (M071) + 1 byte loại gói (type).
 */
public class PacketCodec {

    public static class MetaPacket {
        public final int fileId;
        public final long fileSize;
        public final int totalChunks;
        public final int chunkSize;
        public final byte[] sha256; // 32 bytes
        public final int unicastPort;
        public final String fileName;

        public MetaPacket(int fileId, long fileSize, int totalChunks, int chunkSize,
                          byte[] sha256, int unicastPort, String fileName) {
            this.fileId = fileId;
            this.fileSize = fileSize;
            this.totalChunks = totalChunks;
            this.chunkSize = chunkSize;
            this.sha256 = sha256;
            this.unicastPort = unicastPort;
            this.fileName = fileName;
        }
    }

    public static class DataPacket {
        public final int fileId;
        public final int chunkIndex;
        public final int totalChunks;
        public final int roundNumber;
        public final byte[] data;

        public DataPacket(int fileId, int chunkIndex, int totalChunks, int roundNumber, byte[] data) {
            this.fileId = fileId;
            this.chunkIndex = chunkIndex;
            this.totalChunks = totalChunks;
            this.roundNumber = roundNumber;
            this.data = data;
        }
    }

    public static class EndRoundPacket {
        public final int fileId;
        public final int roundNumber;
        public final int nackWindowMs;

        public EndRoundPacket(int fileId, int roundNumber, int nackWindowMs) {
            this.fileId = fileId;
            this.roundNumber = roundNumber;
            this.nackWindowMs = nackWindowMs;
        }
    }

    public static class ChunkRange {
        public final int start;
        public final int end; // inclusive

        public ChunkRange(int start, int end) {
            this.start = start;
            this.end = end;
        }

        @Override
        public String toString() {
            return start == end ? String.valueOf(start) : (start + "-" + end);
        }
    }

    public static class NackPacket {
        public final int fileId;
        public final int receiverId;
        public final List<ChunkRange> ranges;

        public NackPacket(int fileId, int receiverId, List<ChunkRange> ranges) {
            this.fileId = fileId;
            this.receiverId = receiverId;
            this.ranges = ranges;
        }
    }

    /**
     * Kiểm tra 4 byte định danh đầu gói có khớp với magic (M071) hay không.
     */
    public static boolean hasValidMagic(byte[] buf, int length, String expectedMagic) {
        if (buf == null || length < 5) return false;
        byte[] expected = expectedMagic.getBytes(StandardCharsets.US_ASCII);
        return buf[0] == expected[0]
                && buf[1] == expected[1]
                && buf[2] == expected[2]
                && buf[3] == expected[3];
    }

    public static String extractMagicDisplay(byte[] buf, int length) {
        int n = Math.min(4, Math.max(0, length));
        StringBuilder ascii = new StringBuilder();
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < n; i++) {
            int b = buf[i] & 0xFF;
            ascii.append((b >= 32 && b <= 126) ? (char) b : '.');
            if (i > 0) hex.append(' ');
            hex.append(String.format("%02X", b));
        }
        return "\"" + ascii + "\" [" + hex + "]";
    }

    public static byte getPacketType(byte[] buf) {
        return buf[4];
    }

    // ==================== ENCODE ====================

    public static byte[] encodeMeta(String magic, MetaPacket meta) {
        byte[] nameBytes = meta.fileName.getBytes(StandardCharsets.UTF_8);
        int totalLen = 4 + 1 + 4 + 8 + 4 + 2 + 32 + 2 + 2 + nameBytes.length;
        ByteBuffer bb = ByteBuffer.allocate(totalLen);
        bb.put(magic.getBytes(StandardCharsets.US_ASCII));
        bb.put(ProtocolConfig.TYPE_META);
        bb.putInt(meta.fileId);
        bb.putLong(meta.fileSize);
        bb.putInt(meta.totalChunks);
        bb.putShort((short) meta.chunkSize);
        bb.put(meta.sha256, 0, 32);
        bb.putShort((short) meta.unicastPort);
        bb.putShort((short) nameBytes.length);
        bb.put(nameBytes);
        return bb.array();
    }

    public static byte[] encodeData(String magic, int fileId, int chunkIndex,
                                    int totalChunks, int roundNumber, byte[] data, int dataLen) {
        int totalLen = 4 + 1 + 4 + 4 + 4 + 2 + 2 + dataLen;
        ByteBuffer bb = ByteBuffer.allocate(totalLen);
        bb.put(magic.getBytes(StandardCharsets.US_ASCII));
        bb.put(ProtocolConfig.TYPE_DATA);
        bb.putInt(fileId);
        bb.putInt(chunkIndex);
        bb.putInt(totalChunks);
        bb.putShort((short) roundNumber);
        bb.putShort((short) dataLen);
        bb.put(data, 0, dataLen);
        return bb.array();
    }

    public static byte[] encodeEndRound(String magic, int fileId, int roundNumber, int nackWindowMs) {
        ByteBuffer bb = ByteBuffer.allocate(13);
        bb.put(magic.getBytes(StandardCharsets.US_ASCII));
        bb.put(ProtocolConfig.TYPE_END_ROUND);
        bb.putInt(fileId);
        bb.putShort((short) roundNumber);
        bb.putShort((short) nackWindowMs);
        return bb.array();
    }

    public static byte[] encodeNack(String magic, int fileId, int receiverId, List<ChunkRange> ranges) {
        int count = Math.min(ranges.size(), ProtocolConfig.MAX_RANGES_PER_NACK);
        ByteBuffer bb = ByteBuffer.allocate(15 + count * 8);
        bb.put(magic.getBytes(StandardCharsets.US_ASCII));
        bb.put(ProtocolConfig.TYPE_NACK);
        bb.putInt(fileId);
        bb.putInt(receiverId);
        bb.putShort((short) count);
        for (int i = 0; i < count; i++) {
            ChunkRange r = ranges.get(i);
            bb.putInt(r.start);
            bb.putInt(r.end);
        }
        return bb.array();
    }

    // ==================== DECODE ====================

    public static MetaPacket decodeMeta(byte[] buf, int length) {
        if (length < 59) throw new IllegalArgumentException("Gói META quá ngắn: " + length);
        ByteBuffer bb = ByteBuffer.wrap(buf, 5, length - 5);
        int fileId = bb.getInt();
        long fileSize = bb.getLong();
        int totalChunks = bb.getInt();
        int chunkSize = bb.getShort() & 0xFFFF;
        byte[] sha256 = new byte[32];
        bb.get(sha256);
        int unicastPort = bb.getShort() & 0xFFFF;
        int nameLen = bb.getShort() & 0xFFFF;
        if (bb.remaining() < nameLen) {
            throw new IllegalArgumentException("Gói META thiếu byte tên tệp");
        }
        byte[] nameBytes = new byte[nameLen];
        bb.get(nameBytes);
        String fileName = new String(nameBytes, StandardCharsets.UTF_8);
        return new MetaPacket(fileId, fileSize, totalChunks, chunkSize, sha256, unicastPort, fileName);
    }

    public static DataPacket decodeData(byte[] buf, int length) {
        if (length < 21) throw new IllegalArgumentException("Gói DATA quá ngắn: " + length);
        ByteBuffer bb = ByteBuffer.wrap(buf, 5, length - 5);
        int fileId = bb.getInt();
        int chunkIndex = bb.getInt();
        int totalChunks = bb.getInt();
        int roundNumber = bb.getShort() & 0xFFFF;
        int dataLen = bb.getShort() & 0xFFFF;
        if (bb.remaining() < dataLen) {
            throw new IllegalArgumentException("Gói DATA thiếu dữ liệu: cần " + dataLen);
        }
        byte[] data = new byte[dataLen];
        bb.get(data);
        return new DataPacket(fileId, chunkIndex, totalChunks, roundNumber, data);
    }

    public static EndRoundPacket decodeEndRound(byte[] buf, int length) {
        if (length < 13) throw new IllegalArgumentException("Gói END_ROUND quá ngắn: " + length);
        ByteBuffer bb = ByteBuffer.wrap(buf, 5, length - 5);
        int fileId = bb.getInt();
        int roundNumber = bb.getShort() & 0xFFFF;
        int nackWindowMs = bb.getShort() & 0xFFFF;
        return new EndRoundPacket(fileId, roundNumber, nackWindowMs);
    }

    public static NackPacket decodeNack(byte[] buf, int length) {
        if (length < 15) throw new IllegalArgumentException("Gói NACK quá ngắn: " + length);
        ByteBuffer bb = ByteBuffer.wrap(buf, 5, length - 5);
        int fileId = bb.getInt();
        int receiverId = bb.getInt();
        int rangeCount = bb.getShort() & 0xFFFF;
        if (bb.remaining() < rangeCount * 8) {
            throw new IllegalArgumentException("Gói NACK thiếu dữ liệu dải khối");
        }
        List<ChunkRange> ranges = new ArrayList<>(rangeCount);
        for (int i = 0; i < rangeCount; i++) {
            int start = bb.getInt();
            int end = bb.getInt();
            ranges.add(new ChunkRange(start, end));
        }
        return new NackPacket(fileId, receiverId, ranges);
    }

    /**
     * Nén danh sách các khối còn thiếu từ BitSet thành danh sách các dải [start, end] liên tiếp.
     * Ví dụ: thiếu khối 120, 121, ..., 135 -> ChunkRange(120, 135).
     */
    public static List<ChunkRange> compressMissingRanges(BitSet received, int totalChunks) {
        List<ChunkRange> ranges = new ArrayList<>();
        int idx = received.nextClearBit(0);
        while (idx < totalChunks) {
            int nextSet = received.nextSetBit(idx);
            int end = (nextSet == -1 || nextSet > totalChunks) ? (totalChunks - 1) : (nextSet - 1);
            ranges.add(new ChunkRange(idx, end));
            idx = received.nextClearBit(end + 1);
        }
        return ranges;
    }
}
