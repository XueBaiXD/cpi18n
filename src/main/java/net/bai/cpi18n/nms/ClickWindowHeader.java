package net.bai.cpi18n.nms;

/** Read just windowId and raw slot; never decode changed items, NBT or component maps. */
public final class ClickWindowHeader {
    public final int windowId;
    public final int slot;

    private ClickWindowHeader(int windowId, int slot) {
        this.windowId = windowId;
        this.slot = slot;
    }

    public static final class Format {
        public final int protocol;
        public final int maxBytes;

        private Format(int protocol, int maxBytes) {
            this.protocol = protocol;
            this.maxBytes = maxBytes;
        }

        public ClickWindowHeader read(byte[] prefix) {
            if (prefix == null || prefix.length < 3 || prefix.length > maxBytes) return null;
            Cursor in = new Cursor(prefix);
            int id = maxBytes == 12 ? in.varInt() : prefix[in.pos++] & 255;
            if (id < 0 || (maxBytes != 3 && in.varInt() < 0) || in.pos + 2 > prefix.length) return null;
            int slot = (short) (((prefix[in.pos] & 255) << 8) | (prefix[in.pos + 1] & 255));
            return new ClickWindowHeader(id, slot);
        }
    }

    /**
     * PE 2.14.0 uses the server wire protocol for this packet. Its Spigot version detector can
     * fall back to 1.8.8 on an unknown server: never interpret that guess as a legacy packet.
     * Wire format selection is separate from NMS member detection. A future protocol is unknown.
     */
    public static Format detect(String bukkitVersion, String peRelease, int protocol) {
        if (bukkitVersion == null || peRelease == null || protocol < 47 || protocol > 777) return null;
        int separator = bukkitVersion.indexOf("-R");
        String release = separator < 0 ? bukkitVersion : bukkitVersion.substring(0, separator);
        // PE enumerates only 1.8 / 1.8.3 / 1.8.8. All ten released 1.8.x versions use protocol 47.
        if (protocol == 47 || is18(release) || is18(peRelease)) {
            return protocol == 47 && is18(release) && is18(peRelease) ? new Format(47, 3) : null;
        }
        if (!release.equals(peRelease) || (protocol < 775 && !release.startsWith("1."))) return null;
        if (protocol == 775 && !(release.equals("26.1") || release.equals("26.1.1") || release.equals("26.1.2"))) return null;
        if (protocol == 776 && !release.equals("26.2")) return null;
        if (protocol == 777 && !release.equals("26.3")) return null;
        return new Format(protocol, protocol < 756 ? 3 : protocol < 768 ? 8 : 12);
    }

    private static boolean is18(String release) {
        return release.equals("1.8") || release.length() == 5 && release.startsWith("1.8.")
                && release.charAt(4) >= '1' && release.charAt(4) <= '9';
    }

    private static final class Cursor {
        private final byte[] bytes;
        private int pos;
        Cursor(byte[] bytes) { this.bytes = bytes; }

        // Only non-negative, canonical IDs. An oversized, truncated or unusual encoding is not evidence.
        int varInt() {
            int value = 0;
            for (int i = 0; i < 5 && pos < bytes.length; i++) {
                int b = bytes[pos++] & 255;
                if (i == 4 && b > 7) return -1;
                value |= (b & 127) << (7 * i);
                if ((b & 128) == 0) return i > 0 && b == 0 ? -1 : value;
            }
            return -1;
        }
    }
}
