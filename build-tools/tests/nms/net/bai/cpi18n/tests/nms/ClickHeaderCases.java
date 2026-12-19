package net.bai.cpi18n.tests.nms;

import java.nio.ByteBuffer;
import java.util.Arrays;
import net.bai.cpi18n.nms.ClickWindowHeader;
import net.bai.cpi18n.nms.ClickWindowHeader.Format;
import static net.bai.cpi18n.tests.nms.NmsRegressionTest.eq;

final class ClickHeaderCases {
    static void run() {
        Format legacy = format("1.8.9", "1.8.8", 47, 3);
        Format middle = format("1.17.1", "1.17.1", 756, 8);
        Format modern = format("1.21.2", "1.21.2", 768, 12);
        versionBounds();
        offset("legacy byte id, signed slot", legacy, bytes(0xff, 0x80, 0), 255, Short.MIN_VALUE);
        offset("byte id, two-byte state", middle, bytes(0xfe, 0xac, 2, 0xff, 0xff), 254, -1);
        offset("two-byte id, three-byte state", modern, bytes(0xac, 2, 0x80, 0x80, 1, 0xfc, 0x19), 300, -999);
        for (Format f : new Format[] { legacy, middle, modern }) {
            invalid("null prefix", f, null);
            invalid("empty prefix", f, bytes());
            invalid("only two bytes", f, bytes(0x7f, 0x7f));
            invalid("caller passed an unbounded prefix", f, new byte[f.maxBytes + 1]);
        }
        invalid("legacy slot truncated", legacy, bytes(0xff, 0x80));
        invalid("middle slot truncated", middle, bytes(0xff, 0, 0x80));
        invalid("modern slot truncated", modern, bytes(0x80, 1, 0, 0xff));
        invalid("truncated middle state", middle, bytes(1, 0x80, 0x80));
        invalid("truncated modern id", modern, bytes(0x80, 0x80, 0x80));
        invalid("truncated modern state", modern, bytes(1, 0x80, 0x80));
        varints(middle, modern);
    }

    private static void versionBounds() {
        format("1.8", "1.8.3", 47, 3);
        format("1.17", "1.17", 755, 3);
        format("1.21.1", "1.21.1", 767, 8);
        format("26.1.2", "26.1.2", 775, 12);
        format("26.2", "26.2", 776, 12);
        format("26.3", "26.3", 777, 12);
        unavailable("missing Bukkit release", null, "1.8.8", 47);
        unavailable("missing PE release", "1.8.8", null, 47);
        unavailable("before supported protocols", "1.7.10", "1.7.10", 46);
        unavailable("PE guessed legacy on new Bukkit", "1.21.4-R0.1-SNAPSHOT", "1.8.8", 47);
        unavailable("unknown 1.8 subrelease does not match PE guess", "1.8.10", "1.8.8", 47);
        unavailable("two different contemporary releases", "1.21.2", "1.21.3", 768);
        unavailable("modern names with fallback legacy wire id", "1.21.4", "1.21.4", 47);
        unavailable("legacy names with a modern wire id", "1.8.8", "1.8.8", 768);
        unavailable("unknown release with otherwise recognised wire id", "future", "future", 768);
        unavailable("26.x paired with previous protocol", "26.1", "26.1", 774);
        unavailable("future wire protocol", "26.4", "26.4", 778);
        unavailable("unrecognised release on protocol 775", "26.1.3", "26.1.3", 775);
        unavailable("unrecognised release on protocol 776", "26.2.1", "26.2.1", 776);
        unavailable("unrecognised release on protocol 777", "26.3.1", "26.3.1", 777);
    }

    private static void varints(Format middle, Format modern) {
        byte[] slot = bytes(0x12, 0x34);
        for (int v : new int[] { 0, 1, 127, 128, 16383, 16384, 0x1fffff, 0x200000,
                0xfffffff, 0x10000000, Integer.MAX_VALUE }) {
            byte[] encoded = encode(v);
            // Exercise every base-128 width boundary in each position, including a full 12-byte header.
            header("middle state=" + v, middle.read(join(bytes(0xff), encoded, slot)), 255, 0x1234);
            header("modern id/state=" + v, modern.read(join(encoded, encoded, slot)), v, 0x1234);
        }
        for (byte[] bad : new byte[][] {
                bytes(0x80, 0),                            // overlong zero
                bytes(0x81, 0),                            // overlong one
                bytes(0x80, 0x80, 0x80, 0x80, 0),         // a fifth byte with no value
                bytes(0x80, 0x80, 0x80, 0x80, 8),         // 2^31
                bytes(0xff, 0xff, 0xff, 0xff, 0x0f),      // -1
                bytes(0x80, 0x80, 0x80, 0x80, 0x10),      // 2^32 (would wrap to zero)
                bytes(0x80, 0x80, 0x80, 0x80, 0x80, 1)    // sixth byte
        }) {
            String label = Arrays.toString(bad);
            invalid("middle state " + label, middle, join(bytes(1), bad, slot));
            invalid("modern id " + label, modern, join(bad, bytes(0), slot));
            invalid("modern state " + label, modern, join(bytes(0), bad, slot));
        }
        header("maximum short", modern.read(bytes(0, 0, 0x7f, 0xff)), 0, Short.MAX_VALUE);
    }

    // Format.read accepts a bounded prefix, not an offset parameter. Model the caller's absolute
    // getBytes(readerIndex, ...) with a JDK buffer. Bytes before readerIndex and after limit are not input.
    private static void offset(String label, Format f, byte[] headerBytes, int id, int slot) {
        byte[] storage = new byte[64];
        Arrays.fill(storage, (byte) 0xec);
        int start = 7;
        System.arraycopy(headerBytes, 0, storage, start, headerBytes.length);
        ByteBuffer buf = ByteBuffer.wrap(storage);
        buf.position(start);
        buf.limit(start + headerBytes.length + 16); // opaque packet payload is longer than the cap
        header(label, boundedRead(f, buf), id, slot);
        eq(label + ": preserved readerIndex", start, buf.position());
        // The missing low slot byte still exists in the backing array, but is not readable.
        buf.limit(start + headerBytes.length - 1);
        eq(label + ": short readable region", null, boundedRead(f, buf));
        eq(label + ": preserved index on failure", start, buf.position());
    }

    private static ClickWindowHeader boundedRead(Format f, ByteBuffer buf) {
        byte[] prefix = new byte[Math.min(f.maxBytes, buf.remaining())];
        for (int i = 0; i < prefix.length; i++) prefix[i] = buf.get(buf.position() + i);
        byte[] before = prefix.clone();
        ClickWindowHeader result = f.read(prefix);
        eq("prefix remains read-only", true, Arrays.equals(before, prefix));
        return result;
    }

    private static Format format(String bukkit, String pe, int protocol, int maxBytes) {
        Format f = ClickWindowHeader.detect(bukkit + "-R0.1-SNAPSHOT", pe, protocol);
        eq("format available: " + bukkit, true, f != null);
        eq("detected protocol: " + bukkit, protocol, f.protocol);
        eq("bounded prefix: " + bukkit, maxBytes, f.maxBytes);
        return f;
    }
    private static void unavailable(String label, String bukkit, String pe, int protocol) {
        eq(label, null, ClickWindowHeader.detect(bukkit, pe, protocol));
    }
    private static void invalid(String label, Format f, byte[] data) {
        eq(label, null, f.read(data));
    }
    private static void header(String label, ClickWindowHeader got, int id, int slot) {
        eq(label + ": present", true, got != null);
        eq(label + ": window", id, got.windowId);
        eq(label + ": slot", slot, got.slot);
    }
    private static byte[] bytes(int... values) {
        byte[] b = new byte[values.length];
        for (int i = 0; i < values.length; i++) b[i] = (byte) values[i];
        return b;
    }
    private static byte[] encode(int value) {
        byte[] out = new byte[5];
        int used = 0;
        do {
            int low = value & 127;
            value >>>= 7;
            out[used++] = (byte) (value == 0 ? low : low | 128);
        } while (value != 0);
        return Arrays.copyOf(out, used);
    }
    private static byte[] join(byte[] a, byte[] b, byte[] c) {
        byte[] out = Arrays.copyOf(a, a.length + b.length + c.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        System.arraycopy(c, 0, out, a.length + b.length, c.length);
        return out;
    }
}
