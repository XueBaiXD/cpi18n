package net.bai.cpi18n.translate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Immutable, bidirectional longest-match index. Readers never traverse the entire glossary. */
public final class CustomTerms {
    public static final class Entry {
        public final String source, english, simplified, traditional;
        public Entry(String source, String english, String simplified, String traditional) {
            this.source = source;
            this.english = english;
            this.simplified = simplified;
            this.traditional = traditional;
        }
    }
    public static final class Match {
        public final int start, end;
        public final String value;
        Match(int start, int end, String value) {
            this.start = start;
            this.end = end;
            this.value = value;
        }
    }
    private static final class Node {
        final Map<Character,Node> next = new HashMap<>();
        Entry entry;
    }
    private final Map<String,Entry> rows = new LinkedHashMap<>();
    private final Node english = new Node(), chinese = new Node();

    public CustomTerms(Iterable<Entry> entries) {
        for (Entry entry : entries) {
            String key = normalize(entry.source);
            rows.remove(key);
            rows.put(key, entry);
        }
        for (Entry entry : rows.values()) {
            insert(english, entry.source, entry);
            insert(chinese, entry.simplified, entry);
            insert(chinese, entry.traditional, entry);
        }
    }

    public CustomTerms with(Entry entry) {
        List<Entry> updated = new ArrayList<>(rows.values());
        updated.add(entry);
        return new CustomTerms(updated);
    }

    public boolean isEmpty() { return rows.isEmpty(); }
    public int size() { return rows.size(); }

    public String englishWord(String word, String target) {
        if (rows.isEmpty() || word == null || target == null) return null;
        target = locale(target);
        if (!target.startsWith("zh")) return null;
        Entry row = rows.get(word.toLowerCase(Locale.ROOT));
        return row == null ? null : output(row, target);
    }

    private static String locale(String code) {
        String key = code.toLowerCase(Locale.ROOT).replace('-', '_');
        return "zh_hk".equals(key) || "zt".equals(key) ? "zh_tw" : key;
    }

    private static String output(Entry row, String target) {
        if (target.startsWith("en")) return row.english;
        return "zh_tw".equals(target) && row.traditional != null && !row.traditional.isEmpty()
                ? row.traditional : row.simplified;
    }
    public static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
    private static void insert(Node node, String text, Entry entry) {
        if (text == null || text.isEmpty()) return;
        String key = normalize(text);
        for (int i = 0; i < key.length(); i++) node = node.next.computeIfAbsent(key.charAt(i), c -> new Node());
        node.entry = entry;
    }
    private static boolean word(char c) {
        return c == '_' || (c < 128 && Character.isLetterOrDigit(c));
    }

    public List<Match> find(String text, String target) {
        if (isEmpty() || text == null || target == null) return Collections.emptyList();
        target = locale(target);
        boolean toEnglish = target.startsWith("en");
        if (!toEnglish && !target.startsWith("zh")) return Collections.emptyList();
        List<Match> matches = null;
        for (int start = 0; start < text.length(); start++) {
            if (start > 0 && word(text.charAt(start)) && word(text.charAt(start - 1))) continue;
            // A bilingual label (e.g. "VIP 商店") may share its first letter with an unrelated
            // English row. Follow both paths, preferring the explicit source on an equal span.
            Node source = toEnglish ? null : english, alias = chinese;
            Entry best = null;
            int end = start;
            for (int i = start; i < text.length(); i++) {
                char c = text.charAt(i);
                if (Character.isWhitespace(c)) {
                    c = ' ';
                    while (i + 1 < text.length() && Character.isWhitespace(text.charAt(i + 1))) i++;
                }
                char folded = Character.toLowerCase(c);
                if (source != null) source = source.next.get(folded);
                if (alias != null) alias = alias.next.get(folded);
                if (source == null && alias == null) break;
                Entry entry = source == null ? null : source.entry;
                if (entry == null && alias != null) entry = alias.entry;
                if (entry != null && (i + 1 == text.length() || !word(c) || !word(text.charAt(i + 1)))) {
                    best = entry;
                    end = i + 1;
                }
            }
            if (best == null) continue;
            String value = output(best, target);
            if (matches == null) matches = new ArrayList<>();
            matches.add(new Match(start, end, value));
            start = end - 1;
        }
        return matches == null ? Collections.emptyList() : matches;
    }
}
