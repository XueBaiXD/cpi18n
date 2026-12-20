package cn.comicalpixel.cpi18n.translate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.bai.cpi18n.translate.ChatEcho;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文本组件处理：同时支持 1.8 的旧版颜色字符串与 JSON 聊天组件。
 */
public final class TextComponents {

    private static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();
    private static final Pattern LEADING_FORMAT =
            Pattern.compile("(?i)^(?:[§&](?:#[0-9a-f]{6}|[0-9a-fk-orx]))+");

    private TextComponents() {
    }

    /**
     * 翻译旧的 § 颜色字符串：保留开头的颜色代码，只翻译正文。
     * 正文首尾的空白会被摘出来，翻译后再原样拼回；正文里的换行按行分别翻译，
     * 避免远程翻译把多行文本压成一行导致排版错位。
     */
    public static String translateLegacy(String text, Function<String, String> translator) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String prefix = "";
        String body = text;
        Matcher matcher = LEADING_FORMAT.matcher(text);
        if (matcher.find()) {
            prefix = matcher.group();
            body = text.substring(prefix.length());
        }
        if (body.isEmpty() || !hasLetter(body)) {
            return text;
        }
        return prefix + translateBody(body, translator);
    }

    /** 按行翻译正文；没有换行时等同于翻译一行。 */
    private static String translateBody(String body, Function<String, String> translator) {
        if (body.indexOf('\n') < 0) {
            return translateLine(body, translator);
        }
        String[] lines = body.split("\n", -1);
        StringBuilder out = new StringBuilder(body.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(translateLine(lines[i], translator));
        }
        return out.toString();
    }

    /** 翻译一行文本，保留行首行尾空白；没有变化时返回原行。 */
    private static String translateLine(String line, Function<String, String> translator) {
        int start = 0;
        int end = line.length();
        while (start < end && Character.isWhitespace(line.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(line.charAt(end - 1))) {
            end--;
        }
        if (start >= end) {
            return line;
        }
        String core = line.substring(start, end);
        if (protectedLine(core)) return line;
        String translated = translator.apply(core);
        if (translated == null || translated.isEmpty() || translated.equals(core)) {
            return line;
        }
        translated = translated.trim();
        if (translated.isEmpty()) {
            return line;
        }
        return line.substring(0, start) + translated + line.substring(end);
    }

    /**
     * 翻译 JSON 聊天组件里的所有 text 节点，其余结构保持不变。
     */
    public static String translateJson(String json, Function<String, String> translator) {
        return new Message(json).translate(translator);
    }

    /** Allow the local sentence matcher to see split labels and values without flattening the JSON tree. */
    public static Function<String,String> contextual(TranslationService service, String locale, Function<String,String> fallback) {
        return new Context(service, locale, fallback);
    }

    private static final class Context implements Function<String,String> {
        final TranslationService service;
        final String locale;
        final Function<String,String> fallback;
        Context(TranslationService service, String locale, Function<String,String> fallback) {
            this.service = service;
            this.locale = locale;
            this.fallback = fallback;
        }
        public String apply(String text) { return fallback.apply(text); }
    }

    private static boolean protectedLine(String raw) {
        if (raw.length() > 4096 || RemoteTranslator.isSensitive(raw)) return true;
        String line = ChatEcho.plain(raw);
        return line.startsWith("/") || ChatEcho.isPrivateMessage(line) || ChatEcho.isChannelMessage(line)
                || (line.length() != raw.length() && RemoteTranslator.isSensitive(line));
    }

    /** Parse only once for player-chat detection, prefetch and translation of the same outgoing packet. */
    public static final class Message {
        private final String original;
        private final JsonElement root;
        private final boolean json;
        private final Display body = new Display();
        private final List<Display> hovers = new ArrayList<>();

        public Message(String value) {
            original = value;
            String trimmed = value == null ? "" : value.trim();
            json = trimmed.startsWith("\"") || trimmed.startsWith("{") || trimmed.startsWith("[");
            JsonElement parsed = null;
            if (json) {
                try {
                    parsed = new JsonParser().parse(trimmed);
                    if (parsed.isJsonObject() || parsed.isJsonArray()) {
                        body.collect(parsed, null, false, false, hovers, 0);
                    }
                } catch (RuntimeException ignored) {
                    // Malformed components are never interpreted as legacy text.
                    parsed = null;
                }
            }
            root = parsed;
        }

        /** Includes visible show_entity senders but never tooltip text or click-event commands. */
        public String visibleText() {
            if (!json) return original == null ? "" : original;
            if (root == null) {
                // A legacy "[VIP] Player: ..." can start with '[' without being a JSON array.
                String value = original.trim();
                return value.startsWith("[") && !value.startsWith("[{") && !value.startsWith("[\"") ? original : "";
            }
            return string(root) ? root.getAsString() : body.joined();
        }

        public boolean any(Predicate<String> predicate) {
            if (original == null || original.isEmpty()) return false;
            if (!json) return predicate.test(original);
            if (root == null) return false;
            if (string(root)) return predicate.test(root.getAsString());
            for (int i = 0; i < body.parts.size(); i++) {
                if (!body.fixed.get(i) && predicate.test(body.parts.get(i))) return true;
            }
            return false;
        }

        public boolean hasTemplate(TranslationService service, String locale) {
            return root != null && !body.blocked() && body.template(service, locale) != null;
        }

        /** A read-only visitor can return its input. Only the final translation may change the tree. */
        public String translate(Function<String, String> translator) {
            if (!json) return translateLegacy(original, translator);
            if (root == null) return original;
            try {
                if (string(root)) {
                    String value = root.getAsString();
                    String translated = translateLegacy(value, translator);
                    return translated.equals(value) ? original : GSON.toJson(translated);
                }
                if (body.blocked()) return original;
                boolean changed = body.translate(translator);
                // Show_text has its own sentence, protection ranges and template slots. It is not a
                // continuation of the chat line and must never affect sender/echo matching.
                for (Display hover : hovers) {
                    if (!hover.blocked()) changed |= hover.translate(translator);
                }
                return changed ? GSON.toJson(root) : original;
            } catch (RuntimeException ignored) {
                return original;
            }
        }
    }

    private static boolean string(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    private static boolean action(JsonElement event, String expected) {
        if (event == null || !event.isJsonObject()) return false;
        JsonElement action = event.getAsJsonObject().get("action");
        return string(action) && expected.equals(action.getAsString());
    }

    private static final Pattern ACCOUNT = Pattern.compile("[~～]?[.*]?[\\p{L}\\p{N}_][\\p{L}\\p{N}_-]{0,15}");
    private static final Pattern UNSAFE_TOOLTIP = Pattern.compile(
            "(?i)(?:^\\s*(?:\\{|\\[\\s*[\\{\"\\[]|\\[[bil];)|\\{[^{}\\r\\n]*:|(?:^|\\s)(?:/[a-z]|https?://|minecraft:))");
    private static final Pattern MESSAGE_TARGET = Pattern.compile(
            "(?i)^/(?:[a-z0-9_.-]+:)?(?:e?(?:msg|message|tell|w|whisper|pm|dm|m|nick|realname|pay|tp|tpa)"
            + "|whois|profile|ignore|report|(?:friend|friends|guild|g|party|p|team|clan|gang)\\h+(?:invite|add|kick|promote|join))"
            + "\\h+([~～]?[.*]?[\\p{L}\\p{N}_-]{1,24})(?:\\h+.*)?$");

    private static boolean identity(JsonObject object) {
        if (action(object.get("hoverEvent"), "show_entity") || action(object.get("hover_event"), "show_entity")) return true;
        JsonElement insertion = object.get("insertion");
        if (string(insertion) && ACCOUNT.matcher(ChatEcho.plain(insertion.getAsString())).matches()) return true;
        // A clickable name is an identity; an unrelated "Click here" button for the same command is not.
        JsonElement click = object.has("clickEvent") ? object.get("clickEvent") : object.get("click_event");
        if (!(action(click, "suggest_command") || action(click, "run_command"))) return false;
        JsonObject event = click.getAsJsonObject();
        JsonElement command = event.has("value") ? event.get("value") : event.get("command");
        if (!string(command)) return false;
        Matcher target = MESSAGE_TARGET.matcher(command.getAsString());
        String text = string(object.get("text")) ? ChatEcho.plain(object.get("text").getAsString()) : "";
        // Empty parents can own a clickable name split between styled children.
        return target.matches() && (target.group(1).equalsIgnoreCase(text) || text.startsWith("~") || text.startsWith("～")
                || (text.isEmpty() && object.has("extra"))
                || (action(click, "suggest_command") && ACCOUNT.matcher(text).matches()));
    }

    /** A single allow-listed walk supplies detection, template matching, rendering and subtitle layout. */
    private static final class Display {
        final List<String> parts = new ArrayList<>();
        final List<Consumer<String>> setters = new ArrayList<>();
        final BitSet fixed = new BitSet(), interactions = new BitSet();
        private boolean invalid;
        private String joined;

        String joined() {
            if (joined == null) joined = String.join("", parts);
            return joined;
        }

        boolean blocked() { return invalid || protectedLine(joined()); }

        private void add(String value, Consumer<String> setter, boolean locked, boolean interactive) {
            if (locked) fixed.set(parts.size());
            if (interactive) interactions.set(parts.size());
            parts.add(value);
            setters.add(setter);
        }

        void collect(JsonElement element, Consumer<String> setter, boolean locked, boolean interactive,
                     List<Display> hovers, int depth) {
            if (element == null || element.isJsonNull() || invalid) return;
            if (depth > 64 || parts.size() > 4096) { invalid = true; return; }
            if (string(element)) {
                if (setter != null) add(element.getAsString(), setter, locked, interactive);
                return;
            }
            if (element.isJsonArray()) {
                JsonArray array = element.getAsJsonArray();
                for (int i = 0; i < array.size(); i++) {
                    final int index = i;
                    collect(array.get(i), s -> array.set(index, new JsonPrimitive(s)), locked, interactive, hovers, depth + 1);
                }
                return;
            }
            if (!element.isJsonObject()) return;
            JsonObject object = element.getAsJsonObject();
            // Never descend into NBT sources, vanilla arguments, separators, interaction data or metadata.
            if (object.has("nbt") || object.has("storage") || object.has("block") || object.has("entity")
                    || object.has("tag") || object.has("components") || (hovers == null && object.has("id"))) return;
            boolean vanilla = object.has("translate") || object.has("selector") || object.has("score") || object.has("keybind");
            locked |= identity(object);
            interactive |= object.has("clickEvent") || object.has("click_event") || object.has("insertion")
                    || object.has("hoverEvent") || object.has("hover_event");
            if (!vanilla && string(object.get("text"))) {
                add(object.get("text").getAsString(), s -> object.addProperty("text", s), locked, interactive);
            }
            JsonElement extra = object.get("extra");
            if (extra != null && extra.isJsonArray()) collect(extra, null, locked, interactive, hovers, depth + 1);
            if (!locked && hovers != null) {
                collectHover(object.get("hoverEvent"), hovers);
                collectHover(object.get("hover_event"), hovers);
            }
        }

        private static void collectHover(JsonElement event, List<Display> hovers) {
            if (!action(event, "show_text")) return;
            JsonObject object = event.getAsJsonObject();
            String key = object.has("contents") ? "contents" : "value";
            JsonElement content = object.get(key);
            if (content == null || content.isJsonNull()) return;
            Display hover = new Display();
            // Deliberately do not recurse into nested hover events, or parse a string as JSON/SNBT.
            hover.collect(content, s -> object.addProperty(key, s), false, false, null, 0);
            String plain = ChatEcho.plain(hover.joined());
            if (!plain.isEmpty() && plain.length() <= 4096 && !UNSAFE_TOOLTIP.matcher(plain).find()) {
                hovers.add(hover);
            }
        }

        List<String> template(TranslationService service, String locale) {
            if (parts.size() < 2 || !fixed.isEmpty()) return null;
            List<String> result = service.templateParts(parts, locale);
            if (result != null) {
                // Never redistribute a literal through an interaction boundary. Styled values stay put.
                for (int i = interactions.nextSetBit(0); i >= 0; i = interactions.nextSetBit(i + 1)) {
                    if (!parts.get(i).equals(result.get(i))) return null;
                }
            }
            return result;
        }

        boolean translate(Function<String,String> translator) {
            if (parts.size() == fixed.cardinality()) return false;
            if (parts.size() == 1) return update(0, translateLegacy(parts.get(0), translator));
            Context context = translator instanceof Context ? (Context) translator : null;
            List<String> result = context == null ? null : template(context.service, context.locale);
            if (result == null) {
                result = TextProtection.translateParts(parts, fixed, interactions, s -> translateLegacy(s, translator),
                        context == null ? null : (word, item) -> {
                            String known = item ? context.service.knownTitle(word, context.locale) : null;
                            return known != null ? known : context.service.translate(word, context.locale, false);
                        });
            }
            boolean changed = false;
            for (int i = 0; i < parts.size(); i++) changed |= update(i, result.get(i));
            return changed;
        }

        boolean update(int index, String value) {
            if (fixed.get(index) || parts.get(index).equals(value)) return false;
            setters.get(index).accept(value);
            return true;
        }
    }

    /**
     * 限制字幕文本长度：软上限内尽量压缩多余空白，超过硬上限时截断并补省略号。
     * 只处理文本节点，保留颜色、加粗、extra 等组件结构；解析失败时原样返回。
     */
    public static String limitSubtitle(String json, int softLimit, int hardLimit) {
        if (json == null || json.isEmpty()) {
            return json;
        }
        String trimmed = json.trim();
        try {
            if (trimmed.startsWith("\"")) {
                JsonElement root = new JsonParser().parse(trimmed);
                if (root.isJsonPrimitive() && root.getAsJsonPrimitive().isString()) {
                    String value = root.getAsString();
                    String limited = limitValue(value, softLimit, hardLimit);
                    return limited.equals(value) ? json : GSON.toJson(limited);
                }
                return json;
            }
            if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) {
                String limited = limitValue(json, softLimit, hardLimit);
                return limited.equals(json) ? json : limited;
            }
            JsonElement root = new JsonParser().parse(trimmed);
            Display display = new Display();
            display.collect(root, null, false, false, null, 0);
            if (display.blocked() || !display.fixed.isEmpty()) return json;
            int visible = visibleLength(display.joined());
            if (visible <= softLimit) return json;
            int[] budget = {Math.max(0, hardLimit - 1)};
            boolean[] cut = new boolean[1];
            boolean changed = false;
            for (int i = 0; i < display.parts.size(); i++) {
                String part = display.parts.get(i);
                changed |= display.update(i, visible > hardLimit ? truncateValue(part, budget, cut) : compactValue(part));
            }
            return changed ? GSON.toJson(root) : json;
        } catch (Exception e) {
            return json;
        }
    }

    private static String limitValue(String value, int softLimit, int hardLimit) {
        if (protectedLine(value)) return value;
        int visible = visibleLength(value);
        if (visible <= softLimit) {
            return value;
        }
        if (visible > hardLimit) {
            int[] budget = {Math.max(0, hardLimit - 1)};
            return truncateValue(value, budget, new boolean[1]);
        }
        String compacted = compactValue(value);
        return visibleLength(compacted) < visible ? compacted : value;
    }

    private static String truncateValue(String value, int[] budget, boolean[] cut) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            // 颜色代码不占可见字符，原样保留，避免把 § 和代码拆开
            if (c == '\u00a7' && i + 1 < value.length()) {
                out.append(c).append(value.charAt(++i));
                continue;
            }
            if (budget[0] <= 0) {
                if (!cut[0]) {
                    out.append('\u2026');
                    cut[0] = true;
                }
                break;
            }
            int codePoint = value.codePointAt(i);
            out.appendCodePoint(codePoint);
            i += Character.charCount(codePoint) - 1;
            budget[0]--;
        }
        return out.toString();
    }

    /** 可见字符数：跳过 § 颜色代码，避免颜色标记被算进长度。 */
    private static int visibleLength(String value) {
        if (value == null) {
            return 0;
        }
        int length = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\u00a7' && i + 1 < value.length()) {
                i++;
                continue;
            }
            i += Character.charCount(value.codePointAt(i)) - 1;
            length++;
        }
        return length;
    }

    /** Preserve a separating space even if it is at the edge of a styled text node. */
    private static String compactValue(String value) {
        StringBuilder out = new StringBuilder(value.length());
        boolean lastWasSpace = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean space = c == ' ' || c == '\t';
            if (!space || !lastWasSpace) out.append(space ? ' ' : c);
            lastWasSpace = space;
        }
        return out.toString();
    }

    /**
     * 遍历 JSON 组件中的 text 节点，任意一个满足条件即返回 true。
     * 用于发包前快速判断“是否真的需要远程翻译”，避免无谓的延迟发送。
     */
    public static boolean anyText(String json, Predicate<String> predicate) {
        return new Message(json).any(predicate);
    }

    public static boolean containsHan(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '\u4E00' && c <= '\u9FFF') || (c >= '\u3400' && c <= '\u4DBF')) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断文本主体是否为中文（汉字数量不少于英文字母），避免把含中文玩家名的英文句子整体跳过。
     */
    public static boolean isMostlyHan(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        int han = 0;
        int latin = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '\u4E00' && c <= '\u9FFF') || (c >= '\u3400' && c <= '\u4DBF')) {
                han++;
            } else if (c < 128 && Character.isLetter(c)) {
                latin++;
            }
        }
        return han > 0 && han >= latin;
    }

    private static boolean hasLetter(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
