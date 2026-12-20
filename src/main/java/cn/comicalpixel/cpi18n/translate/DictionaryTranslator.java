package cn.comicalpixel.cpi18n.translate;

import cn.comicalpixel.cpi18n.lang.DictionaryFile;
import net.bai.cpi18n.translate.CustomTerms;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 内置离线词典翻译器：不联网、同步返回结果。
 * <p>
 * 词典文件格式（UTF-8）：
 * <pre>
 * "welcome to the server":
 *   en: "Welcome to the server"
 *   zh_cn: "欢迎来到服务器"
 * </pre>
 * 繁体中文由简体按字典中的“简->繁”映射自动转换。
 */
public final class DictionaryTranslator implements Translator {

    /**
     * 这些品牌名/专有名词永远保持原样，不参与任何翻译。
     * 服务器自己的模式名（Nodebuff、Classic 等）可通过 config.yml 的
     * translation.protected-words 追加。
     */
    private static final Set<String> DEFAULT_PROTECTED_WORDS = new HashSet<String>(Arrays.asList(
            "comical", "comicalpixel"));

    private static final class WordToken {
        private final String text;
        private final boolean word;
        private final int start;

        private WordToken(String text, boolean word, int start) {
            this.text = text;
            this.word = word;
            this.start = start;
        }
    }

    private static final class Entry {
        private final String english;
        private final String simplified;
        private String traditional;

        private Entry(String english, String simplified) {
            this.english = english;
            this.simplified = simplified;
        }
    }

    private static final class Piece {
        private final String text;
        private final boolean translated;

        private Piece(String text, boolean translated) {
            this.text = text;
            this.translated = translated;
        }
    }

    private static final PlayerNames NO_PLAYERS = new PlayerNames();
    private static final Pattern FORMAT = Pattern.compile("(?i)[§&](?:#[0-9a-f]{6}|[0-9a-fk-orx])");
    private static final String COLORS = "(?:[§&](?:#[0-9a-f]{6}|[0-9a-fk-orx]))*+";
    private static final Pattern ACTION_LABEL = Pattern.compile("(?i)^(" + COLORS + ")"
            + "(?:((?:left |right )?click to) (" + COLORS + "))?"
            + "(mine|prestige|sell all)(?: (" + COLORS + "\\{#0\\}" + COLORS + "))?"
            + "(?: (blocks?|ores?|items?))?([!！.。]?" + COLORS + ")$");
    private final Map<String, Entry> englishIndex = new LinkedHashMap<>();
    private final Set<String> phraseWords = new HashSet<>();
    private final Map<String, Entry> simplifiedIndex = new HashMap<String, Entry>();
    private final Map<String, Entry> traditionalIndex = new HashMap<String, Entry>();
    // Only inspect rules beginning with the current character. Long phrases win over single characters.
    private final Map<Character, List<Map.Entry<String, String>>> toTraditional = new HashMap<>();
    private final Map<Character, List<Map.Entry<String, String>>> toSimplified = new HashMap<>();
    private int conversionCount;
    private final Set<Character> traditionalOnly = new HashSet<Character>();
    private final Set<Character> simplifiedOnly = new HashSet<Character>();
    private final Set<String> protectedWords = new HashSet<String>();
    private volatile CustomTerms custom;
    private int baseTermCount;
    private int maxWords = 1;
    private int maxCjkChars = 1;

    public DictionaryTranslator(File termsFile, File convertFile) throws Exception {
        this(load(termsFile, true), load(convertFile, false));
    }

    public DictionaryTranslator(ConfigurationSection terms, ConfigurationSection conversions) {
        this(terms, conversions, null);
    }

    public DictionaryTranslator(ConfigurationSection terms, ConfigurationSection conversions,
                                Collection<String> extraProtectedWords) {
        this.protectedWords.addAll(DEFAULT_PROTECTED_WORDS);
        if (extraProtectedWords != null) {
            for (String word : extraProtectedWords) {
                if (word == null) {
                    continue;
                }
                String value = word.trim().toLowerCase(Locale.ROOT);
                if (!value.isEmpty()) {
                    this.protectedWords.add(value);
                }
            }
        }
        loadTerms(terms);
        loadConversions(conversions);
        buildIndices();
        addDisplayAliases();
        List<CustomTerms.Entry> overrides = new ArrayList<>();
        if (terms != null) for (String key : terms.getKeys(false)) {
            ConfigurationSection row = terms.getConfigurationSection(key);
            if (row == null || !row.getBoolean("_custom")) continue;
            String zh = row.getString("zh_cn");
            if (zh == null || zh.isEmpty()) continue;
            overrides.add(new CustomTerms.Entry(key, row.getString("en", key), zh, row.getString("zh_tw", toTraditional(zh))));
        }
        custom = new CustomTerms(overrides);
    }

    /**
     * 整段文本是否就是受保护的专有名词（忽略颜色代码与首尾空白）。
     * 用于跳过远程翻译，避免 Nodebuff 这类模式名被模型意译。
     */
    public boolean isProtectedText(String text) {
        if (text == null) {
            return false;
        }
        String value = text.trim();
        if (value.isEmpty()) {
            return false;
        }
        if (value.indexOf('§') >= 0 || value.indexOf('&') >= 0) value = FORMAT.matcher(value).replaceAll("").trim();
        return protectedWords.contains(value.toLowerCase(Locale.ROOT));
    }

    CustomTerms customTerms() { return custom; }

    synchronized CustomTerms.Entry applyTerm(CustomTerms.Entry entry) {
        String tw = entry.traditional;
        if (tw == null || tw.trim().isEmpty()) tw = toTraditional(entry.simplified);
        CustomTerms.Entry normalized = new CustomTerms.Entry(entry.source, entry.english, entry.simplified, tw);
        custom = custom.with(normalized);
        return normalized;
    }

    public int size() {
        return baseTermCount + custom.size();
    }

    boolean containsTerm(String text) {
        return englishIndex.containsKey(text.toLowerCase(Locale.ROOT))
                || simplifiedIndex.containsKey(text) || traditionalIndex.containsKey(text);
    }

    boolean isGlossaryWord(String word) {
        return phraseWords.contains(word.toLowerCase(Locale.ROOT));
    }

    public int conversionSize() {
        return conversionCount;
    }

    /**
     * 简体转繁体，供远程翻译（远程只返回简体）复用同一份转换表。
     */
    public String toTraditional(String simplified) {
        return convert(simplified, toTraditional);
    }

    /**
     * 判断中文文本是简体还是繁体：返回 zh_cn / zh_tw，无法区分时返回 null。
     */
    public String chineseVariant(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        int traditional = 0;
        int simplified = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (traditionalOnly.contains(c)) {
                traditional++;
            } else if (simplifiedOnly.contains(c)) {
                simplified++;
            }
        }
        if (traditional > simplified) {
            return "zh_tw";
        }
        if (simplified > traditional) {
            return "zh_cn";
        }
        return null;
    }

    @Override
    public boolean isSynchronous() {
        return true;
    }

    @Override
    public String translate(String text, String sourceLocale, String targetLocale) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        if (custom.isEmpty() && isProtectedText(text)) return text;
        TextProtection input = TextProtection.prepare(text, NO_PLAYERS, this, targetLocale);
        return input.restore(translatePrepared(input.text, sourceLocale, targetLocale), text);
    }

    String translatePrepared(String text, String sourceLocale, String targetLocale) {
        String source = normalize(sourceLocale);
        String target = normalize(targetLocale);
        if (source.equals(target)) {
            return text;
        }
        // 配置的原文语言是英文，但文本主体已经是中文时按中文处理
        if (source.startsWith("zh") || TextComponents.isMostlyHan(text)) {
            // 原文的简繁由文本本身决定，source 只作为兜底
            String variant = chineseVariant(text);
            if (variant == null) {
                variant = source.startsWith("zh") ? source : "zh_cn";
            }
            boolean traditionalInput = "zh_tw".equals(variant);
            Map<String, Entry> index = traditionalInput ? traditionalIndex : simplifiedIndex;
            Entry exact = index.get(text);
            // A module may use a regional label (e.g. Laser -> 雷射) not present in the conversion table.
            if (exact == null) exact = (traditionalInput ? simplifiedIndex : traditionalIndex).get(text);
            if (exact != null) return output(exact, target);
            String translated = translateCjk(text, index, target);
            if ("zh_tw".equals(target) && !traditionalInput) {
                translated = convert(translated, toTraditional);
            } else if ("zh_cn".equals(target) && traditionalInput) {
                translated = convert(translated, toSimplified);
            }
            return translated;
        }
        Entry exact = englishIndex.get(text.toLowerCase(Locale.ROOT));
        if (exact != null) return output(exact, target);
        if (target.startsWith("zh")) {
            String action = actionLabel(text, target);
            if (action != null) return action;
        }
        String translated = translateEnglish(text, target);
        if ("zh_tw".equals(target)) {
            translated = convert(translated, toTraditional);
        }
        return translated;
    }

    // Only a complete instruction changes the sense of a noun. A bare Mine, Prestige or Sell All
    // keeps its selected dictionary/profile meaning; already masked custom terms are never guessed.
    private String actionLabel(String text, String target) {
        Matcher m = ACTION_LABEL.matcher(text);
        if (!m.matches()) return null;
        String verb = m.group(4).toLowerCase(Locale.ROOT);
        String click = m.group(2), count = m.group(5), noun = m.group(6);
        if (click == null && noun == null || !englishIndex.containsKey(verb)) return null;
        boolean tw = "zh_tw".equals(target);
        String action;
        if ("mine".equals(verb)) {
            if (noun != null && noun.regionMatches(true, 0, "item", 0, 4)) return null;
            action = noun == null ? (tw ? "挖礦" : "挖矿") : "挖掘";
        } else if ("prestige".equals(verb)) {
            if (noun != null || count != null) return null;
            action = tw ? "轉生" : "转生";
        } else {
            if (count != null) return null;
            action = noun == null ? output(englishIndex.get(verb), target) : "出售全部";
        }
        StringBuilder result = new StringBuilder(m.group(1));
        if (click != null) {
            Entry prefix = englishIndex.get(click.toLowerCase(Locale.ROOT));
            if (prefix == null) return null;
            result.append(output(prefix, target)).append(m.group(3));
        }
        result.append(action);
        if (count != null) result.append(count).append(tw ? "個" : "个");
        if (noun != null) {
            Entry item = englishIndex.get(noun.toLowerCase(Locale.ROOT));
            if (item == null) item = lookupSingular(noun);
            if (item == null) return null;
            result.append(output(item, target));
        }
        return result.append(m.group(7)).toString();
    }

    private void loadTerms(ConfigurationSection config) {
        if (config == null) {
            return;
        }
        for (String key : config.getKeys(false)) {
            ConfigurationSection section = config.getConfigurationSection(key);
            // Operator terms live only in the replaceable index. Keeping a second copy here
            // would resurrect the previous reverse translation after a live edit.
            if (section == null || section.getBoolean("_custom")) continue;
            String simplified = section.getString("zh_cn", "");
            if (simplified == null || simplified.trim().isEmpty()) {
                continue;
            }
            simplified = simplified.trim();
            String english = section.getString("en", key);
            Entry entry = new Entry(english == null ? key : english, simplified);
            // Standalone modules use the same explicit zh_tw column as the merged _custom rows.
            String traditional = section.getString("zh_tw");
            if (traditional != null && !traditional.trim().isEmpty()) entry.traditional = traditional.trim();
            englishIndex.put(key.trim().toLowerCase(Locale.ROOT), entry);
            if (!simplifiedIndex.containsKey(simplified)) {
                simplifiedIndex.put(simplified, entry);
            }
            String[] words = key.trim().split("\\s+");
            for (String word : words) phraseWords.add(word.toLowerCase(Locale.ROOT));
            if (words.length > maxWords) {
                maxWords = words.length;
            }
        }
    }

    private void addDisplayAliases() {
        baseTermCount = englishIndex.size();
        for (Entry item : new ArrayList<>(englishIndex.values())) {
            // The key can be a compact plugin ID while en is the actual UI text (e.g. bridge / The Bridge).
            String display = item.english.trim().toLowerCase(Locale.ROOT);
            if (display.isEmpty() || englishIndex.putIfAbsent(display, item) != null) continue;
            String[] words = display.split("\\s+");
            phraseWords.addAll(Arrays.asList(words));
            maxWords = Math.max(maxWords, words.length);
        }
    }

    private void loadConversions(ConfigurationSection config) {
        if (config == null) {
            return;
        }
        for (String key : config.getKeys(false)) {
            String value = config.getString(key);
            if (value == null || value.isEmpty() || value.equals(key)) {
                continue;
            }
            toTraditional.computeIfAbsent(key.charAt(0), c -> new ArrayList<>()).add(new AbstractMap.SimpleImmutableEntry<>(key, value));
            toSimplified.computeIfAbsent(value.charAt(0), c -> new ArrayList<>()).add(new AbstractMap.SimpleImmutableEntry<>(value, key));
            collectVariantChars(key, value, simplifiedOnly, traditionalOnly);
            conversionCount++;
        }
        Comparator<Map.Entry<String, String>> byLength = (a, b) -> Integer.compare(b.getKey().length(), a.getKey().length());
        for (List<Map.Entry<String, String>> bucket : toTraditional.values()) bucket.sort(byLength);
        for (List<Map.Entry<String, String>> bucket : toSimplified.values()) bucket.sort(byLength);
    }

    private void buildIndices() {
        for (Entry entry : englishIndex.values()) {
            if (entry.traditional == null) entry.traditional = convert(entry.simplified, toTraditional);
            if (!traditionalIndex.containsKey(entry.traditional)) {
                traditionalIndex.put(entry.traditional, entry);
            }
            maxCjkChars = Math.max(maxCjkChars, entry.simplified.length());
            maxCjkChars = Math.max(maxCjkChars, entry.traditional.length());
        }
    }

    /**
     * 收集只在简体或只在繁体出现的字符，用于判断文本的简繁属性。
     */
    private static void collectVariantChars(String simplified, String traditional,
                                            Set<Character> simplifiedOnly,
                                            Set<Character> traditionalOnly) {
        for (int i = 0; i < simplified.length(); i++) {
            char c = simplified.charAt(i);
            if (traditional.indexOf(c) < 0) {
                simplifiedOnly.add(c);
            }
        }
        for (int i = 0; i < traditional.length(); i++) {
            char c = traditional.charAt(i);
            if (simplified.indexOf(c) < 0) {
                traditionalOnly.add(c);
            }
        }
    }

    private String translateEnglish(String text, String target) {
        List<WordToken> tokens = tokenize(text);
        boolean[] masked = protectedMask(text);
        List<Piece> pieces = new ArrayList<Piece>();
        int index = 0;
        while (index < tokens.size()) {
            WordToken token = tokens.get(index);
            if (!token.word || isBlocked(tokens, masked, index, index)) {
                pieces.add(new Piece(token.text, false));
                index++;
                continue;
            }
            Entry matched = null;
            int lastWordIndex = -1;
            int wordsAhead = Math.min(maxWords, countWords(tokens, index));
            for (int count = wordsAhead; count >= 1; count--) {
                int end = nthWordIndex(tokens, index, count);
                if (end < 0 || !spacesBetween(tokens, index, end)) {
                    continue;
                }
                if (isBlocked(tokens, masked, index, end)) {
                    continue;
                }
                String phrase = joinWords(tokens, index, end);
                Entry entry = englishIndex.get(phrase.toLowerCase(Locale.ROOT));
                if (entry == null && count == 1) {
                    entry = lookupSingular(phrase);
                }
                if (entry != null) {
                    matched = entry;
                    lastWordIndex = end;
                    break;
                }
            }
            if (matched != null) {
                pieces.add(new Piece(output(matched, target), true));
                index = lastWordIndex + 1;
            } else {
                // 词典里没有的词原样保留；句中只要有一部分命中词典就先输出部分译文，
                // 不再因为个别生词让整句停留在英文。
                pieces.add(new Piece(token.text, false));
                index++;
            }
        }
        boolean translatedAny = false;
        for (Piece piece : pieces) {
            if (piece.translated) {
                translatedAny = true;
                break;
            }
        }
        if (!translatedAny) {
            return text;
        }
        return assemble(pieces, target.startsWith("zh"));
    }

    /**
     * 判断词组内是否包含命令、占位符或受保护的品牌名，这些内容不得参与匹配。
     */
    private boolean isBlocked(List<WordToken> tokens, boolean[] masked, int from, int to) {
        for (int i = from; i <= to && i < tokens.size(); i++) {
            WordToken token = tokens.get(i);
            if (!token.word) {
                continue;
            }
            if (masked[token.start] || isProtectedWord(tokens, i)) {
                return true;
            }
        }
        return false;
    }

    private boolean isProtectedWord(List<WordToken> tokens, int index) {
        String lower = tokens.get(index).text.toLowerCase(Locale.ROOT);
        if (protectedWords.contains(lower)) {
            return true;
        }
        // "Comical§7Pixel" 这类被颜色代码拆开的品牌名，后半部分也不翻译
        if ("pixel".equals(lower) && protectedWords.contains("comical")) {
            for (int i = index - 1; i >= 0; i--) {
                WordToken previous = tokens.get(i);
                if (previous.word) {
                    return "comical".equals(previous.text.toLowerCase(Locale.ROOT));
                }
            }
        }
        return false;
    }

    /**
     * 标记占据位符（%player%、{0}、<name>）的字符区间，避免翻译占位符内部。
     */
    private static boolean[] protectedMask(String text) {
        boolean[] mask = new boolean[text.length()];
        markPairs(text, '%', '%', 32, mask);
        markPairs(text, '{', '}', 48, mask);
        markPairs(text, '<', '>', 32, mask);
        return mask;
    }

    private static void markPairs(String text, char open, char close, int maxLength, boolean[] mask) {
        int index = 0;
        while (index < text.length()) {
            if (text.charAt(index) != open) {
                index++;
                continue;
            }
            int limit = Math.min(text.length() - 1, index + maxLength);
            int end = -1;
            for (int i = index + 1; i <= limit; i++) {
                char c = text.charAt(i);
                if (c == close) {
                    end = i;
                    break;
                }
                if (Character.isWhitespace(c)) {
                    break;
                }
            }
            if (end > index) {
                for (int i = index; i <= end; i++) {
                    mask[i] = true;
                }
                index = end + 1;
            } else {
                index++;
            }
        }
    }

    private String translateCjk(String text, Map<String, Entry> index, String target) {
        List<Piece> pieces = new ArrayList<Piece>();
        int indexAt = 0;
        while (indexAt < text.length()) {
            Entry matched = null;
            int matchedLength = 0;
            // Keep a protected ID as one token: 欢迎{#0} -> Welcome {#0}, not Welcome{#0}.
            if (text.startsWith("{#", indexAt)) {
                int end = text.indexOf('}', indexAt + 2);
                if (end > indexAt) {
                    pieces.add(new Piece(text.substring(indexAt, end + 1), target.startsWith("en")));
                    indexAt = end + 1;
                    continue;
                }
            }
            int max = Math.min(maxCjkChars, text.length() - indexAt);
            for (int length = max; length >= 1; length--) {
                Entry entry = index.get(text.substring(indexAt, indexAt + length));
                if (entry != null) {
                    matched = entry;
                    matchedLength = length;
                    break;
                }
            }
            if (matched != null) {
                pieces.add(new Piece(output(matched, target), true));
                indexAt += matchedLength;
            } else {
                pieces.add(new Piece(String.valueOf(text.charAt(indexAt)), false));
                indexAt++;
            }
        }
        boolean cjkTarget = target.startsWith("zh");
        if (!cjkTarget) {
            // 中文转英文时，只要还有汉字没有被词典覆盖，就整句保持原文，避免半中半英
            for (Piece piece : pieces) {
                if (!piece.translated && TextComponents.containsHan(piece.text)) {
                    return text;
                }
            }
        }
        return assemble(pieces, cjkTarget);
    }

    /**
     * 拼接译文片段：中文目标去掉译词之间的空格，英文目标在相邻译词之间补空格。
     */
    private static String assemble(List<Piece> pieces, boolean cjkTarget) {
        StringBuilder out = new StringBuilder();
        boolean prevTranslated = false;
        boolean sawSpace = false;
        for (int i = 0; i < pieces.size(); i++) {
            Piece piece = pieces.get(i);
            if (piece.translated) {
                if (!cjkTarget) {
                    if (prevTranslated && !sawSpace) {
                        out.append(' ');
                    } else if (!prevTranslated && out.length() > 0
                            && isHan(out.charAt(out.length() - 1)) && isLatin(piece.text)) {
                        out.append(' ');
                    }
                }
                out.append(piece.text);
                prevTranslated = true;
                sawSpace = false;
            } else if (isWhitespaceOnly(piece.text)) {
                if (cjkTarget && prevTranslated && hasTranslatedAfter(pieces, i)) {
                    prevTranslated = false;
                    continue;
                }
                out.append(piece.text);
                sawSpace = true;
            } else {
                if (!cjkTarget && out.length() > 0) {
                    char last = out.charAt(out.length() - 1);
                    if ((isLatin(String.valueOf(last)) && isHan(piece.text.charAt(0)))
                            || (isHan(last) && isLatin(piece.text))) {
                        out.append(' ');
                    }
                }
                out.append(piece.text);
                prevTranslated = false;
                sawSpace = false;
            }
        }
        return out.toString();
    }

    private static boolean hasTranslatedAfter(List<Piece> pieces, int from) {
        for (int i = from + 1; i < pieces.size(); i++) {
            Piece piece = pieces.get(i);
            if (piece.translated) {
                return true;
            }
            if (!isWhitespaceOnly(piece.text)) {
                return false;
            }
        }
        return false;
    }

    private static boolean isWhitespaceOnly(String text) {
        if (text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                return false;
            }
        }
        return true;
    }

    private static boolean isLatin(String text) {
        return !text.isEmpty() && text.charAt(0) < 128 && Character.isLetterOrDigit(text.charAt(0));
    }

    private static boolean isHan(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
    }

    private static String output(Entry entry, String target) {
        if ("zh_tw".equals(target)) {
            return entry.traditional;
        }
        if (target.startsWith("zh")) {
            return entry.simplified;
        }
        return entry.english;
    }

    private Entry lookupSingular(String word) {
        String lower = word.toLowerCase(Locale.ROOT);
        if (lower.endsWith("ies") && lower.length() > 3) {
            Entry entry = englishIndex.get(lower.substring(0, lower.length() - 3) + "y");
            if (entry != null) {
                return entry;
            }
        }
        if (lower.endsWith("es") && lower.length() > 2) {
            Entry entry = englishIndex.get(lower.substring(0, lower.length() - 2));
            if (entry != null) {
                return entry;
            }
        }
        if (lower.endsWith("s") && lower.length() > 1) {
            Entry entry = englishIndex.get(lower.substring(0, lower.length() - 1));
            if (entry != null) {
                return entry;
            }
        }
        return null;
    }

    private static List<WordToken> tokenize(String text) {
        List<WordToken> tokens = new ArrayList<WordToken>();
        int index = 0;
        while (index < text.length()) {
            // 以 / 开头的内容视为指令（如 /spawn、/lang），整段保持原样
            if (text.charAt(index) == '/') {
                int start = index;
                index++;
                while (index < text.length() && !Character.isWhitespace(text.charAt(index))) {
                    index++;
                }
                tokens.add(new WordToken(text.substring(start, index), false, start));
                continue;
            }
            boolean word = Character.isLetter(text.charAt(index));
            int start = index;
            if (word) {
                while (index < text.length() && Character.isLetter(text.charAt(index))) {
                    index++;
                }
            } else {
                // 非字母片段遇到 / 时要断开，确保指令能被单独识别
                while (index < text.length() && !Character.isLetter(text.charAt(index))
                        && text.charAt(index) != '/') {
                    char current = text.charAt(index);
                    index++;
                    // 跳过颜色/格式代码，避免 §aWelcome 里的 a 被当成单词开头
                    if ((current == '\u00a7' || current == '&') && index < text.length()) {
                        index++;
                    }
                }
            }
            tokens.add(new WordToken(text.substring(start, index), word, start));
        }
        return tokens;
    }

    private int countWords(List<WordToken> tokens, int from) {
        int count = 0;
        for (int index = from; index < tokens.size() && count < maxWords; index++) {
            WordToken token = tokens.get(index);
            if (token.word) {
                count++;
            } else if (!isWhitespaceOnly(token.text)) {
                break;
            }
        }
        return count;
    }

    private static int nthWordIndex(List<WordToken> tokens, int from, int count) {
        int seen = 0;
        for (int index = from; index < tokens.size(); index++) {
            if (tokens.get(index).word) {
                seen++;
                if (seen == count) {
                    return index;
                }
            }
        }
        return -1;
    }

    private static boolean spacesBetween(List<WordToken> tokens, int from, int to) {
        for (int index = from + 1; index < to; index++) {
            WordToken token = tokens.get(index);
            if (token.word) {
                continue;
            }
            for (int i = 0; i < token.text.length(); i++) {
                char c = token.text.charAt(i);
                if (c != ' ' && c != '\t') {
                    return false;
                }
            }
        }
        return true;
    }

    private static String joinWords(List<WordToken> tokens, int from, int to) {
        StringBuilder builder = new StringBuilder();
        for (int index = from; index <= to; index++) {
            WordToken token = tokens.get(index);
            if (!token.word) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(token.text);
        }
        return builder.toString();
    }

    private static String convert(String text, Map<Character, List<Map.Entry<String, String>>> rules) {
        if (text == null || text.isEmpty() || rules.isEmpty()) return text;
        StringBuilder result = null;
        int copied = 0;
        for (int i = 0; i < text.length(); i++) {
            List<Map.Entry<String, String>> matches = rules.get(text.charAt(i));
            if (matches == null) continue;
            for (Map.Entry<String, String> rule : matches) {
                if (!text.startsWith(rule.getKey(), i)) continue;
                if (result == null) result = new StringBuilder(text.length());
                result.append(text, copied, i).append(rule.getValue());
                copied = i + rule.getKey().length();
                i = copied - 1;
                break;
            }
        }
        return result == null ? text : result.append(text, copied, text.length()).toString();
    }

    private static String normalize(String locale) {
        if (locale == null) {
            return "en_us";
        }
        String lower = locale.toLowerCase(Locale.ROOT).replace('-', '_');
        if (lower.startsWith("en")) {
            return "en_us";
        }
        if (lower.startsWith("zh_tw") || lower.startsWith("zh_hk") || "zt".equals(lower)) {
            return "zh_tw";
        }
        if (lower.startsWith("zh")) {
            return "zh_cn";
        }
        return lower;
    }

    private static YamlConfiguration load(File file, boolean terms) throws Exception {
        try (Reader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            return terms ? DictionaryFile.readTerms(reader) : DictionaryFile.read(reader);
        }
    }
}
