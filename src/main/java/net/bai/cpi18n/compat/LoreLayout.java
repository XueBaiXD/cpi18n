package net.bai.cpi18n.compat;

import cn.comicalpixel.cpi18n.translate.RemoteTranslator;
import cn.comicalpixel.cpi18n.translate.TextComponents;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Join only soft line breaks in prose. Never move a component, a style change or a value across rows. */
public final class LoreLayout {
    private static final int MAX_PHRASE = 300; // TranslationService's remote lookup limit
    private static final int MAX_DELTA = 2;
    // Gson's lenient parser would turn the legacy decoration [Legendary] into a JSON string array.
    private static final Pattern UNQUOTED = Pattern.compile("^\\s*+[\\[{]\\s*+(?![\\[{\"])");
    private static final Pattern LEADING_VALUE = Pattern.compile("^\\s*+\\{[\\w.:%#-]+\\}");
    private static final Pattern PREFIX = Pattern.compile(
            "(?i)(?:§x(?:§[0-9a-f]){6}|&x(?:&[0-9a-f]){6}|[§&][0-9a-flnor])++");
    private static final Pattern PROSE = Pattern.compile("[\\p{L}][\\p{L}\\p{M} ,，、'’\\-]*[.!?。！？]?");
    private static final Pattern LABEL = Pattern.compile("(?i)^(?:(?:(?:shift|left|right)[ -])*(?:click|press|sneak)"
            + "|damage|defen[sc]e|health|armor|durability|level|rarity|cost|price|requires?|cooldown|when (?:in|on|equipped)"
            + "|attack (?:damage|speed)|crit(?:ical)? (?:chance|damage)|soulbound|unbreakable|not trade?able|cannot be traded"
            + "|buy|sell|purchase|upgrade|reward|progress|balance|remaining|left click|right click)\\b"
            + "|^(?:点击|點擊|左[键鍵]|右[键鍵]|按下|伤害|傷害|攻击|攻擊|防御|防禦|生命|耐久|价格|價格|等级|等級|冷却|冷卻|不可|无法|無法)");
    private static final Pattern LEAD = Pattern.compile("(?i)^(?:a|an|the|this|these|those|it|you|your|if|when|while|use|hold) ");
    private static final Pattern OPEN_END = Pattern.compile("(?i)(?:,| (?:a|an|the|your|its|of|for|in|to|from|on|with|by|and|or|that|which|can|will|is|are))$");
    private static final Pattern CONTINUATION = Pattern.compile("^(?:and|or|but|that|which|who|when|while|where|to|of|for|in"
            + "|from|with|by|on|into|as|the|a|an|your|its|[a-z]{3,}(?:ed|ing)) ");
    private static final Pattern HAN_LINK = Pattern.compile("(?:[，、的地得在向从從为為由被把让讓使将將与與和或并並而可会會能是于於着著了时時]|可以|能够|能夠)$");
    private static final Pattern HAN_CONTINUATION = Pattern.compile("^[的地得而并並以或与與和在向从從由被使让讓就将將却卻也更来來]|^(?:可以|能够|能夠)");
    private static final Pattern HAN_RESTART = Pattern.compile("^(?:这是|這是|这件|這件|该物品|該物品|装备时|裝備時)");
    private static final String STOP = ".!?。！？";

    // Hard paragraph boundaries. Single rows can still contain translatable spans.
    private static final Pattern FIXED = Pattern.compile("[/／|│┃─━▀-▟■□▪▫▮▯▰▱▬❚●○◆◇♥♡❤★☆•✦▶➤\\p{Zl}\\p{Zp}]"
            + "|[-=+#<>]{3,}|I{5,}|%[^%\\s]+%|\\{[^{}\\s]+\\}");
    private static final Pattern EMPTY = Pattern.compile("(?i)(?:[§&][0-9a-fk-orx]|[\\s\\p{Z}])*+");
    private static final Pattern FRAME = Pattern.compile("(?i)§.?|&[0-9a-fk-orx]|[+\\-]?\\p{Sc}?\\p{N}++(?:[.,]\\p{N}++)*+[%％]?| {2,}|[\\[\\]{}<>»«]");

    // Consume whole tokens before looking at a digit, slash, percent sign or bracket in isolation.
    private static final String FORMAT = "(?i:[§&](?:x(?:[§&][0-9a-f]){6}|#[0-9a-f]{6}|[0-9a-fk-orx])|§.?)";
    private static final String PLACEHOLDER = "%[^%\\s]{1,128}%|%%|%(?:\\d+\\$)?[-+,#]*\\d*(?:\\.\\d+)?[a-zA-Z]"
            + "|\\$?\\{[^{}\\r\\n]{1,128}\\}|<[^<>\\s]{1,128}>";
    private static final String LINK = "(?i:https?://|ftp://|www\\.)[^\\s<>§]+|(?<![\\w.+-])[\\w.+-]++@[\\w.-]+\\.[a-zA-Z]{2,}";
    // Keep command arguments together. A delimiter or an explanatory clause ends the command.
    private static final String COMMAND = "[/／]++(?:" + FORMAT + ")*+(?!\\p{N})(?:[\\w:.-]++|[\\p{L}\\p{N}_.:-]++)"
            + "(?: (?:" + FORMAT + ")*+(?!(?:when|then|to|for|now|and|or)\\b)[\\w@:.+~-]++)*+";
    private static final String VALUE = "(?i:(?<!\\w)x)?[+\\-−]?\\p{Sc}?[+\\-−]?\\p{N}++(?:[.,:/-]\\p{N}++)*+"
            + "(?:[%％]|(?i:ms|[kmgbtshdx])(?=\\d|\\W|$))?";
    // Never detach a name/ID from an embedded digit and then offer its alphabetic half as a word.
    private static final String IDENTIFIER = "(?<!\\w)(?:[a-z_]\\w*:[a-z_][a-z0-9_./-]*"
            + "|(?![xX]\\d)[a-zA-Z_]++[0-9]\\w*|[a-zA-Z]+_\\w+)(?!\\w)";
    private static final String DECORATION = "[\\p{So}\\p{Co}\\u2190-\\u21ff\\u2500-\\u27bf\\u2b00-\\u2bff"
            + "\\ufe0f\\u200d\\x{1f3fb}-\\x{1f3ff}•·»«›‹|/／%％\\[\\]{}<>【】\\p{Zl}\\p{Zp}]"
            + "|[-=+#*_~:]{3,}|(?:[Il](?:" + FORMAT + ")*+){4,}+|\\h{2,}";
    // A language key goes to LanguageManager as one unit; its "18" is not an inline number.
    private static final Pattern TOKEN = Pattern.compile("(i18n:[\\w.-]++)|(" + FORMAT + ")|" + LINK + "|" + PLACEHOLDER + "|"
            + COMMAND + "|" + IDENTIFIER + "|" + VALUE + "|" + DECORATION);
    private static final Pattern CODES = Pattern.compile(FORMAT);
    private static final Pattern END_CODES = Pattern.compile("(?:" + FORMAT + ")++\\h*+$");

    private LoreLayout() {
    }

    /**
     * Width is in approximate display columns (average Latin glyph = 1, Han = 2); nonpositive = auto.
     * For example, [§7Use this key to, §7open the gate.] looks up "Use this key to open the gate." once.
     * At width 8, "使用这把钥匙打开大门。" becomes [§7使用这把, §7钥匙打开, §7大门。].
     * Neither a cache miss nor a rejected result causes a second, per-line lookup. Input is never mutated.
     */
    public static List<String> translate(List<String> lines, Function<String, String> localizer, int width) {
        return translate(lines, localizer, width, null);
    }

    /** Same token protection as paragraph mode, but keep every original line break. */
    public static List<String> translateLines(List<String> lines, Function<String, String> localizer) {
        if (lines == null || lines.isEmpty() || localizer == null) return lines;
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) out.add(single(line, localizer));
        return out.equals(lines) ? lines : out;
    }

    /** localFallback is optional and must never queue a remote request, even on a cache miss. */
    public static List<String> translate(List<String> lines, Function<String, String> localizer, int width,
                                         Function<String, String> localFallback) {
        if (lines == null || lines.isEmpty() || localizer == null) return lines;
        int count = lines.size();
        int growth = Math.min(MAX_DELTA, Math.max(0, 256 - count));
        Row[] rows = new Row[count];
        if (count > 1) {
            int i = 0;
            for (String line : lines) rows[i++] = Row.read(line);
        }
        List<String> out = new ArrayList<>(count);
        for (int start = 0; start < count; ) {
            Row first = rows[start];
            int end = start + 1;
            String phrase = first == null ? null : first.body;
            while (end < count && first != null && first.sameStyle(rows[end])) {
                String space = separator(rows[end - 1].body, rows[end].body, end == start + 1);
                if (space == null || phrase.length() + space.length() + rows[end].body.length() > MAX_PHRASE) break;
                phrase += space + rows[end].body;
                end++;
            }
            if (end == start + 1) {
                out.add(single(lines.get(start), localizer, localFallback == localizer ? null : localFallback));
            } else {
                int budget = width > 0 ? Math.min(width, 4096) * 6 : 0;
                if (budget == 0) {
                    for (int i = start; i < end; i++) budget = Math.max(budget, pixels(rows[i].body, first.bold));
                }
                int delta = out.size() - start;
                int original = end - start;
                // Bound the net change for the item as well as for each paragraph. Never grow past 256.
                int min = Math.max(1, original - Math.min(MAX_DELTA, MAX_DELTA + delta));
                int max = original + Math.min(MAX_DELTA, growth - delta);
                List<String> parts = paragraph(phrase, localizer, budget, first.bold, min, max);
                if (parts != null) {
                    for (String part : parts) out.add(first.render(part));
                } else if (localFallback == null || localFallback == localizer) {
                    out.addAll(lines.subList(start, end));
                } else {
                    for (int i = start; i < end; i++) {
                        String text = proseTranslation(rows[i].body, localFallback);
                        out.add(text == null ? lines.get(i) : rows[i].render(text));
                    }
                }
            }
            start = end;
        }
        return out.equals(lines) ? lines : out;
    }

    /** Keep the normal contextual/template path for prose. Only mixed rows need fragment lookups. */
    private static String single(String raw, Function<String, String> localizer) {
        return single(raw, localizer, null);
    }

    private static String single(String raw, Function<String, String> localizer, Function<String, String> localFallback) {
        if (raw == null || EMPTY.matcher(raw).matches()) return raw;
        try {
            boolean unquoted = UNQUOTED.matcher(raw).find();
            if (unquoted && raw.trim().startsWith("{") && !LEADING_VALUE.matcher(raw).find()) return raw;
            if (unquoted && raw.trim().startsWith("[") && !raw.contains("]")) return raw;
            TextComponents.Message line = null;
            boolean json = !unquoted && component(raw);
            String text = raw;
            if (json) {
                line = new TextComponents.Message(raw);
                StringBuilder visible = new StringBuilder();
                line.any(part -> { visible.append(part); return false; });
                text = visible.toString();
            }
            if (text.isEmpty() || !valid(text)) return raw;

            BitSet locked = protectedSpans(text);
            if (locked != null) {
                // Never expose a detached argument to the callback after removing a sensitive label.
                if (RemoteTranslator.isSensitive(text)) return raw;
                if (json) return translateNodes(line, text, locked, localizer);
                String result = fragments(text, locked, localizer);
                return component(raw) == component(result) ? result : raw;
            }
            if (unquoted) return raw;
            if (!json) line = new TextComponents.Message(raw);
            String before = frame(line);
            String result = json && (raw.contains("hoverEvent") || raw.contains("hover_event"))
                    ? translateNodes(line, text, null, localizer) : line.translate(localizer);
            if (!raw.equals(result) && json == component(result) && before != null
                    && before.equals(frame(new TextComponents.Message(result)))) return result;
            // A sentence lookup can lose an interior colour. Recover only from the local cache
            // and dictionary; never follow a remote miss with multiple remote fragment requests.
            if (!json && localFallback != null && !RemoteTranslator.isSensitive(text)) {
                BitSet colors = new BitSet();
                Matcher codes = CODES.matcher(text);
                while (codes.find()) colors.set(codes.start(), codes.end());
                int first = colors.nextClearBit(0);
                if (colors.nextSetBit(first) >= 0) return fragments(text, colors, localFallback);
            }
            return raw;
        } catch (RuntimeException ignored) {
            return raw;
        }
    }

    private static boolean component(String raw) {
        String text = raw.trim();
        return text.startsWith("{") || text.startsWith("[") || text.startsWith("\"");
    }

    // A normal inline colour alone does not break a sentence/template into separate requests.
    private static BitSet protectedSpans(String text) {
        Matcher token = TOKEN.matcher(text);
        boolean trailing = (text.indexOf('§') >= 0 || text.indexOf('&') >= 0) && END_CODES.matcher(text).find();
        while (token.find()) {
            if (token.start(1) >= 0 || (!trailing && token.start(2) >= 0 && token.end() - token.start() == 2)) continue;
            BitSet locked = new BitSet(text.length());
            token.reset();
            while (token.find()) if (token.start(1) < 0) locked.set(token.start(), token.end());
            if (text.indexOf('§') >= 0 || text.indexOf('&') >= 0) protectAcrossColors(text, locked);
            return locked;
        }
        return null;
    }

    /** A colour can split a unit, a placeholder or even an account name. Match the displayed
     * text as well as the wire representation and project spans back without editing any codes. */
    private static void protectAcrossColors(String text, BitSet locked) {
        Matcher codes = CODES.matcher(text);
        if (!codes.find()) return;
        int[] offset = new int[text.length()];
        StringBuilder plain = new StringBuilder(text.length());
        int start = 0;
        do {
            while (start < codes.start()) {
                offset[plain.length()] = start;
                plain.append(text.charAt(start++));
            }
            start = codes.end();
        } while (codes.find());
        while (start < text.length()) {
            offset[plain.length()] = start;
            plain.append(text.charAt(start++));
        }
        Matcher match = TOKEN.matcher(plain);
        while (match.find()) {
            if (match.start(1) < 0) locked.set(offset[match.start()], offset[match.end() - 1] + 1);
        }
    }

    /**
     * Classify across node boundaries (e.g. "%player_" + "name%"), but edit only the original
     * text nodes. Message visits visible literals in order, possibly omitting protected ranges,
     * outer styles or whole nodes. Never consume a subsequent tooltip as another lore fragment.
     */
    private static String translateNodes(TextComponents.Message line, String visible, BitSet locked,
                                         Function<String, String> localizer) {
        int[] cursor = {0};
        return line.translate(key -> {
            int from = visible.indexOf(key, cursor[0]);
            if (from < 0) return key;
            cursor[0] = from + key.length();
            if (locked == null) return localizer.apply(key);
            return fragments(key, locked.get(from, cursor[0]), localizer);
        });
    }

    /** Copy the protected spans and all surrounding separators verbatim, even on a lookup miss. */
    private static String fragments(String text, BitSet locked, Function<String, String> localizer) {
        StringBuilder out = new StringBuilder(text.length());
        int copied = 0;
        for (int start = locked.nextClearBit(0); start < text.length(); ) {
            int end = locked.nextSetBit(start);
            if (end < 0) end = text.length();
            int next = locked.nextClearBit(end);
            while (start < end && !Character.isLetter(text.codePointAt(start))) {
                start += Character.charCount(text.codePointAt(start));
            }
            while (end > start && !Character.isLetter(text.codePointBefore(end)) && !continuation(text.codePointBefore(end))) {
                end -= Character.charCount(text.codePointBefore(end));
            }
            if (start < end) {
                String source = text.substring(start, end);
                String value = proseTranslation(source, localizer);
                if (value != null && !TOKEN.matcher(value).find()) {
                    out.append(text, copied, start).append(value);
                    copied = end;
                }
            }
            start = next;
        }
        return copied == 0 ? text : out.append(text, copied, text.length()).toString();
    }

    // Compare visible nodes, not serialized JSON (Gson may escape e.g. an ampersand or an equals sign).
    private static String frame(TextComponents.Message line) {
        StringBuilder tokens = new StringBuilder();
        boolean invalid = line.any(part -> {
            if (!valid(part)) return true;
            Matcher matcher = TOKEN.matcher(part);
            int start = 0;
            while (matcher.find()) {
                if (matcher.start(1) >= 0) continue;
                tokens.append(ink(part, start, matcher.start())).append(matcher.group()).append('\0');
                start = matcher.end();
            }
            tokens.append(ink(part, start, part.length()));
            tokens.append('\n');
            return false;
        });
        return invalid ? null : tokens.toString();
    }

    private static char ink(String text, int from, int to) {
        for (int i = from; i < to; i++) if (!Character.isWhitespace(text.charAt(i))) return '+';
        return '-';
    }

    // A lowercase continuation alone is weak evidence: require a sentence opening, a grammatical
    // link, or a substantial clause with a closing mark. Don't join adjacent title/attribute labels.
    private static String separator(String left, String right, boolean first) {
        int last = left.codePointBefore(left.length()), next = right.codePointAt(0);
        if (STOP.indexOf(last) >= 0) return null;
        boolean closes = STOP.indexOf(right.charAt(right.length() - 1)) >= 0;
        if (han(next) && (han(last) || last == '，' || last == '、')) {
            if (left.length() < (first ? 5 : 2) || right.length() < 2 || HAN_RESTART.matcher(right).find()) return null;
            return HAN_LINK.matcher(left).find() || HAN_CONTINUATION.matcher(right).find()
                    || (closes && left.length() >= 7) ? "" : null;
        }
        if (!Character.isLowerCase(next) || (!Character.isLowerCase(last) && last != ',')) return null;
        int gap = left.indexOf(' ');
        if (first && (gap < 0 || left.length() < 5
                || Character.isUpperCase(left.codePointAt(left.lastIndexOf(' ') + 1)))) return null;
        if (OPEN_END.matcher(left).find() || CONTINUATION.matcher(right).find()) return " ";
        if (LEAD.matcher(right).find() || (!closes && right.indexOf(' ') < 0)) return null;
        if (LEAD.matcher(left).find()) return " ";
        return closes && (!first || left.indexOf(' ', gap + 1) >= 0) ? " " : null;
    }

    private static boolean han(int cp) {
        return Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN;
    }

    /** Only a literal string or a flat, strictly allow-listed text style can be repeated on new rows. */
    private static final class Row {
        final JsonElement style; // null = legacy; JsonNull = JSON string; otherwise an object with an empty text slot
        final String prefix, body, suffix;
        final boolean bold;

        Row(JsonElement style, String prefix, String body, String suffix) {
            this.style = style;
            this.prefix = prefix;
            this.body = body;
            this.suffix = suffix;
            boolean thick = style instanceof JsonObject && style.getAsJsonObject().has("bold")
                    && style.getAsJsonObject().get("bold").getAsBoolean();
            for (int i = 1; i < prefix.length(); i += 2) {
                char code = Character.toLowerCase(prefix.charAt(i));
                if (code == 'l') thick = true;
                else if (code != 'n' && code != 'o') thick = false;
            }
            bold = thick;
        }

        static Row read(String raw) {
            if (raw == null || raw.isEmpty() || raw.length() > 1024) return null;
            String text = raw.trim();
            JsonElement style = null;
            if (text.startsWith("[") || UNQUOTED.matcher(text).find()) return null;
            if (text.startsWith("{") || text.startsWith("\"")) {
                JsonElement root;
                try {
                    root = new JsonParser().parse(text);
                } catch (RuntimeException ignored) {
                    return null;
                }
                if (root.isJsonObject()) {
                    JsonObject object = root.getAsJsonObject();
                    root = object.get("text");
                    object.addProperty("text", ""); // Leave the key in its original position.
                    for (Map.Entry<String, JsonElement> e : object.entrySet()) {
                        if (!"text".equals(e.getKey()) && !simple(e.getKey(), e.getValue())) return null;
                    }
                    style = object;
                } else style = JsonNull.INSTANCE;
                if (root == null || !root.isJsonPrimitive() || !root.getAsJsonPrimitive().isString()) return null;
                text = root.getAsString();
            } else if (!text.equals(raw)) return null;
            Matcher codes = PREFIX.matcher(text);
            int from = codes.lookingAt() ? codes.end() : 0;
            int to = text.endsWith("§r") || text.endsWith("&r") ? text.length() - 2 : text.length();
            if (to <= from || to - from > MAX_PHRASE) return null;
            String body = text.substring(from, to);
            if (body.endsWith(" ") || body.contains("  ") || !PROSE.matcher(body).matches()
                    || LABEL.matcher(body).find() || protectedSpans(body) != null) return null;
            return new Row(style, text.substring(0, from), body, text.substring(to));
        }

        private static boolean simple(String key, JsonElement value) {
            if (!value.isJsonPrimitive()) return false;
            JsonPrimitive v = value.getAsJsonPrimitive();
            if ("color".equals(key)) return v.isString();
            return v.isBoolean() && ("bold".equals(key) || "italic".equals(key) || "underlined".equals(key)
                    || (!v.getAsBoolean() && ("strikethrough".equals(key) || "obfuscated".equals(key))));
        }

        boolean sameStyle(Row other) {
            return other != null && prefix.equals(other.prefix) && suffix.equals(other.suffix)
                    && Objects.equals(style, other.style);
        }

        String render(String part) {
            String value = prefix + part + suffix;
            if (style == null) return value;
            if (style.isJsonNull()) return new JsonPrimitive(value).toString();
            JsonObject object = style.getAsJsonObject().deepCopy();
            object.addProperty("text", value);
            return object.toString();
        }
    }

    private static String proseTranslation(String phrase, Function<String, String> localizer) {
        String text;
        try {
            text = localizer.apply(phrase);
        } catch (RuntimeException ignored) {
            return null;
        }
        if (text == null || text.length() > 1200 || !valid(text) || FIXED.matcher(text).find()) return null;
        text = text.trim();
        if (phrase.equals(text) || text.isEmpty() || text.indexOf('§') >= 0 || FRAME.matcher(text).find()
                || text.codePoints().noneMatch(Character::isLetter)) return null;
        return text;
    }

    private static List<String> paragraph(String phrase, Function<String, String> localizer, int budget,
                                          boolean bold, int min, int max) {
        String text = proseTranslation(phrase, localizer);
        if (text == null) return null;
        int total = pixels(text, bold);
        if (total > max * budget * 2) return null;
        if (min > 1) budget = Math.min(budget, (total + min - 1) / min);
        List<String> parts = wrap(text, budget, bold);
        // A small amount of slack is preferable to clipping text or placing a lone word on an extra row.
        if (parts.size() > max) parts = wrap(text, budget + budget / 4, bold);
        if (parts.size() < min || parts.size() > max) return null;
        for (String part : parts) if (pixels(part, bold) > Math.max(96, budget * 2)) return null;
        return parts;
    }

    private static boolean valid(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.isISOControl(cp) || Character.getType(cp) == Character.SURROGATE) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    /** Prefer spaces and CJK boundaries. An indivisible token may overhang; never slice a word or emoji. */
    private static List<String> wrap(String text, int budget, boolean bold) {
        List<String> parts = new ArrayList<>();
        int start = 0, cut = 0, used = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (i > start && boundary(text.codePointBefore(i), cp)) cut = i;
            used += advance(cp, bold);
            if (used > budget && cut > start) {
                parts.add(text.substring(start, cut));
                start = cut + (text.charAt(cut) == ' ' ? 1 : 0);
                used = 0;
                i = start;
            } else i += Character.charCount(cp);
        }
        if (start < text.length()) parts.add(text.substring(start));
        return parts;
    }

    private static boolean boundary(int prev, int next) {
        if (next == ' ') return true;
        if (prev == ' ' || prev == 0x200d || continuation(next)) return false;
        if ("，。！？；：、,.!?;:）】》」』’”)]".indexOf(next) >= 0 || "（【《「『‘“([".indexOf(prev) >= 0) return false;
        return cjk(prev) || cjk(next);
    }

    private static boolean cjk(int cp) {
        return (cp >= 0x2e80 && cp <= 0x9fff) || (cp >= 0xac00 && cp <= 0xd7af)
                || (cp >= 0xf900 && cp <= 0xfaff) || (cp >= 0xff01 && cp <= 0xff60) || cp >= 0x20000;
    }

    private static boolean continuation(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK || cp == 0x200d || (cp >= 0x1f3fb && cp <= 0x1f3ff);
    }

    private static int pixels(String text, boolean bold) {
        int used = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            used += advance(cp, bold);
            i += Character.charCount(cp);
        }
        return used;
    }

    private static int advance(int cp, boolean bold) {
        if (continuation(cp)) return 0;
        int pixels = 6;
        if (cjk(cp) || cp >= 0x1f000) pixels = 12;
        else if ("!.,:;i|'".indexOf(cp) >= 0) pixels = 2;
        else if ("`l".indexOf(cp) >= 0) pixels = 3;
        else if (" It[]\"".indexOf(cp) >= 0) pixels = 4;
        else if ("fk(){}<>".indexOf(cp) >= 0) pixels = 5;
        return bold ? pixels + 1 : pixels;
    }
}
