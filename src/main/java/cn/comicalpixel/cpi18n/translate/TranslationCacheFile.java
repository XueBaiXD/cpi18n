package cn.comicalpixel.cpi18n.translate;

import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** temp.yml maps locale -> literal source text -> translation. Never interpret user text as a Bukkit path. */
public final class TranslationCacheFile {
    private TranslationCacheFile() {}

    public static final class Snapshot {
        public final Map<String, String> entries = new LinkedHashMap<>();
        public final Map<String, Long> writtenAt = new LinkedHashMap<>();
        // Absent on both legacy formats. Never assume unsigned data came from the current model.
        public final Map<String, String> fingerprints = new LinkedHashMap<>();
        public int invalid;

        void put(String key, String text, long at, String fingerprint) {
            entries.put(key, text);
            writtenAt.put(key, at);
            if (fingerprint == null) fingerprints.remove(key);
            else fingerprints.put(key, fingerprint);
        }
    }

    public static Snapshot read(Path file, int limit) throws IOException {
        Snapshot data = new Snapshot();
        if (Files.notExists(file)) return data;
        long modified = Files.getLastModifiedTime(file).toMillis();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Node root = new Yaml().compose(reader);
            if (root == null) return data;
            if (!(root instanceof MappingNode)) throw new IOException("缓存根节点必须是语言映射");
            for (NodeTuple group : ((MappingNode) root).getValue()) {
                String locale = scalar(group.getKeyNode());
                if (blank(locale) || locale.indexOf('\0') >= 0 || !(group.getValueNode() instanceof MappingNode)) {
                    data.invalid++;
                    continue;
                }
                for (NodeTuple pair : ((MappingNode) group.getValueNode()).getValue()) {
                    String source = scalar(pair.getKeyNode()), translation = scalar(pair.getValueNode());
                    // Legacy files use plain strings. New files keep a timestamp with each translation,
                    // so writing one fresh result cannot extend every old result indefinitely.
                    long at = modified;
                    String fingerprint = null;
                    if (pair.getValueNode() instanceof MappingNode) {
                        for (NodeTuple prop : ((MappingNode) pair.getValueNode()).getValue()) {
                            String key = scalar(prop.getKeyNode());
                            if ("text".equals(key)) translation = scalar(prop.getValueNode());
                            if ("fingerprint".equals(key)) fingerprint = scalar(prop.getValueNode());
                            if ("saved".equals(key)) {
                                try { at = Long.parseLong(scalar(prop.getValueNode())); }
                                catch (NumberFormatException ignored) { at = modified; }
                            }
                        }
                    }
                    if (blank(source) || blank(translation)) {
                        data.invalid++;
                    } else if (data.entries.size() < limit) {
                        data.put(key(locale, source), translation, at, fingerprint);
                    }
                }
            }
        }
        return data;
    }

    static String key(String locale, String source) { return locale + '\0' + source; }

    /** Length-prefixed UTF-8 fields. Neither gateway URLs nor model/configuration text go into YAML. */
    static String fingerprint(String... fields) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                byte[] bytes = field == null ? new byte[0] : field.getBytes(StandardCharsets.UTF_8);
                int length = bytes.length;
                for (int shift = 24; shift >= 0; shift -= 8) digest.update((byte) (length >>> shift));
                digest.update(bytes);
            }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest());
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static String scalar(Node node) {
        return node instanceof ScalarNode && !org.yaml.snakeyaml.nodes.Tag.NULL.equals(node.getTag())
                ? ((ScalarNode) node).getValue() : null;
    }

    private static boolean blank(String text) { return text == null || text.trim().isEmpty(); }

    static void write(Path file, Map<String, String> entries) throws IOException {
        write(file, entries, java.util.Collections.emptyMap());
    }

    static void write(Path file, Map<String, String> entries, Map<String, Long> times) throws IOException {
        write(file, entries, times, java.util.Collections.emptyMap());
    }

    static void write(Path file, Snapshot snapshot) throws IOException {
        write(file, snapshot.entries, snapshot.writtenAt, snapshot.fingerprints);
    }

    private static void write(Path file, Map<String, String> entries, Map<String, Long> times,
                              Map<String, String> fingerprints) throws IOException {
        Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            String key = entry.getKey();
            int split = key.indexOf('\0');
            String source = key.substring(split + 1);
            if (split <= 0 || blank(source)) continue;
            Object value = entry.getValue();
            if (times.containsKey(key)) {
                Map<String,Object> record = new LinkedHashMap<>();
                record.put("text", value);
                record.put("saved", times.get(key));
                if (fingerprints.containsKey(key)) record.put("fingerprint", fingerprints.get(key));
                value = record;
            }
            groups.computeIfAbsent(key.substring(0, split), k -> new LinkedHashMap<>()).put(source, value);
        }
        Path target = file.toAbsolutePath();
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), "cpi18n-cache-", ".tmp");
        try {
            try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                new Yaml().dump(groups, writer);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
