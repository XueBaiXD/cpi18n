package cn.comicalpixel.cpi18n.translate;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Standalone source fixture, no Bukkit or sockets. Run in a separate JVM from RealtimeCases. */
public final class RemoteCases {
    private static final Gson GSON = new Gson();
    private static final String KEY = "fixture-private-key";
    private static final String PRIVATE = "fixture-private-body";
    private static final Fixture HTTP = new Fixture();
    private static final RemoteTranslator REMOTE = new RemoteTranslator(
            "fixture://user:pass@local/v1/chat/completions/?key=" + KEY + "#private", "fixture", KEY, 2000, 1024, null);

    private static final class Fixture extends URLStreamHandler {
        final ArrayDeque<Integer> statuses = new ArrayDeque<>();
        final List<JsonObject> requests = new ArrayList<>();
        int opened, disconnected, read;
        long declaredLength = -1;
        String retryAfter, response;
        boolean broken;

        @Override protected HttpURLConnection openConnection(URL url) {
            equal("/v1/chat/completions", url.getPath());
            check(("key=" + KEY).equals(url.getQuery()), "query was changed");
            opened++;
            int status = statuses.isEmpty() ? 200 : statuses.removeFirst();
            return new HttpURLConnection(url) {
                final ByteArrayOutputStream body = new ByteArrayOutputStream();
                @Override public void disconnect() { disconnected++; }
                @Override public boolean usingProxy() { return false; }
                @Override public void connect() { throw new AssertionError("unexpected connect"); }
                @Override public OutputStream getOutputStream() { return body; }
                @Override public int getResponseCode() throws IOException {
                    check(!getInstanceFollowRedirects(), "automatic redirects enabled");
                    equal("POST", getRequestMethod());
                    check(("Bearer " + KEY).equals(getRequestProperty("Authorization")), "missing authorization");
                    String json = new String(body.toByteArray(), StandardCharsets.UTF_8);
                    check(!json.contains(KEY), "key in request payload");
                    Fixture.this.requests.add(GSON.fromJson(json, JsonObject.class));
                    if (broken) throw new IOException("HTTP 400 " + KEY + " " + PRIVATE);
                    return status;
                }
                @Override public String getHeaderField(String name) {
                    return "Retry-After".equalsIgnoreCase(name) ? retryAfter : null;
                }
                @Override public long getContentLengthLong() { return declaredLength; }
                @Override public InputStream getErrorStream() { throw new AssertionError("read error page"); }
                @Override public InputStream getInputStream() {
                    check(status == 200 && declaredLength < 100000, "read rejected response");
                    read++;
                    return new ByteArrayInputStream(response.getBytes(StandardCharsets.UTF_8));
                }
            };
        }

        String prompt() {
            return requests.get(requests.size() - 1).getAsJsonArray("messages").get(0)
                    .getAsJsonObject().get("content").getAsString();
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void equal(Object want, Object got) {
        if (!java.util.Objects.equals(want, got)) throw new AssertionError("expected " + want + ", got " + got);
    }

    private static String repeat(char c, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    private static String completion(String text) {
        return "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":"
                + GSON.toJson(text) + "}}]}";
    }

    private static String translate(String input, String answer) throws Exception {
        HTTP.response = completion(answer);
        return REMOTE.translate(input, "en_us", "zh_cn");
    }

    private static IOException failure() throws Exception {
        try {
            REMOTE.translate("Unknown phrase", "en_us", "zh_cn");
            throw new AssertionError("failure was accepted");
        } catch (IOException e) {
            check(!e.toString().contains(KEY) && !e.toString().contains(PRIVATE), "secret in diagnostic");
            check(e.getCause() == null && e.getSuppressed().length == 0, "unsafe nested exception");
            return e;
        }
    }

    private static void privacy() throws Exception {
        equal("fixture://local/v1", REMOTE.getEndpoint());
        equal("fixture", REMOTE.getModel());
        RemoteTranslator hidden = new RemoteTranslator("fixture://local/" + KEY + "/v1", KEY, KEY, 1000, 128, null);
        check(!hidden.getEndpoint().contains(KEY) && !hidden.getModel().contains(KEY), "key in status display");
        int calls = HTTP.opened;
        for (String input : new String[]{"/login hunter", "Please /L secret", "§a/authme:register abc abc",
                "x /ch§bangepassword old new", "/msg Steve private", "/reg", "/2fa 123456", "Your password is hunter", "pa&bssword: hunter",
                "token greed1234", "Access Token Greed", "pwd=secret", "Bearer abcdefg", "sk-0123456789abcd", "API-Key: <redacted>", "access_token=<redacted>",
                "Secret key: abc", "Verification code 492038", "OTP: 3910", "密码：示例", "密碼為 abc", "密钥=example",
                "您的验证码是 234567", "驗證碼 123456", "pa\u200bssword=example",
                "/essentials:reply private", "Click /minecraft:tell Gold private", "/e§bmsg Gold private",
                "[Party] [VIP] Gold: private", "[Gold ➜ me] private", "Guild > ~Gold: private",
                "From [VIP] Gold: private", "【私聊】小白：内容", "/g chat private"}) {
            check(RemoteTranslator.isSensitive(input), "credential not detected: " + input);
            equal(null, translate(input, "不应发送"));
        }
        for (String label : new String[]{null, "", "Change Password", "§bReset Password", "Login successful",
                "Password is incorrect", "API Key Settings", "Verification code sent", "Token Shop", "Token Balance: 30", "Token Finder", "Token Greed", "Token Multiplier", "Token Booster", "修改密码", "验证码已发送", "Click /lobby"}) {
            check(!RemoteTranslator.isSensitive(label), "unrelated UI filtered: " + label);
        }
        equal(null, translate("Do not send " + KEY, "不应发送"));
        for (String input : new String[]{"Guild: Gold Shop", "Team Name: Diamond", "Player: Apple", "昵称：黄金",
                "Pet name: Apple", "You named your sword Gold", "/sethome Gold", "/warp Diamond"}) {
            equal(null, translate(input, "不应发送"));
        }
        equal(null, translate(repeat('a', 601), "截断"));
        equal(calls, HTTP.opened);
    }

    private static void formatting() throws Exception {
        equal("欢迎 {#0}", translate("Welcome {#0}", "欢迎 {0}"));
        String prompt = HTTP.prompt();
        check(prompt.contains("Minecraft") && prompt.contains("中文") && prompt.contains("顺序")
                && !prompt.contains("{#0}") && prompt.endsWith("\n\nWelcome {0}"), "prompt or template changed");
        equal("§a欢迎   {#0} §7▰▰▱", translate("§aWelcome   {#0} §7▰▰▱", "{0}欢迎 {1} {2} {3}{4}"));
        check(HTTP.prompt().endsWith("\n\n{0}Welcome{1}{2} {3}{4}"), "spacing/bar leaked");
        equal("  标题\t \t副标题　 ", translate("  Title\t \tSubtitle　 ", "{0}标题{1}副标题{2}"));
        equal("保留  间距", translate("Keep spacing", "保留  间距"));
        equal("进度 [====---]", translate("Progress [====---]", "进度 {0}"));
        equal("进度 {#0}/{#1}", translate("Progress {#0}/{#1}", "进度 {0}/{1}"));
        String color = "§x§1§2§3§4§5§6";
        String suffix = " &#ABCDEF❤ &b%player_name% <rank> /shop %1$s";
        equal(color + "能量" + suffix, translate(color + "Power" + suffix, "{0}能量 {1}{2} {3}{4} {5} {6} {7}"));
        check(HTTP.prompt().endsWith("\n\n{0}Power {1}{2} {3}{4} {5} {6} {7}"), "raw formatting leaked");
        equal("译文", translate("Hello", "<think>hidden</think>\n“译文”"));
        HTTP.response = completion("Join {0}");
        equal("Join {#0}", REMOTE.translate("加入 {#0}", "zh_cn", "en_us"));
        HTTP.response = completion("Mine {0} blocks");
        equal("Mine 三千 blocks", REMOTE.translate("挖掘三千个方块", "zh_cn", "en_us"));
        check(HTTP.prompt().endsWith("\n\n挖掘{0}个方块"), "Han count leaked");
        equal("进度 2.5万", translate("Progress 2.5万", "进度 {0}"));
        equal("点击 /guild invite Gold", translate("Click /guild invite Gold", "点击 {0}"));
        check(HTTP.prompt().endsWith("\n\nClick {0}") && !HTTP.prompt().contains("Gold"), "command argument leaked");
        HTTP.response = completion("转生 {0}");
        equal("转生 {#0}", REMOTE.translate("Prestige {#0}", "en_us", "zh_cn", "prison", "scoreboard"));
        check(HTTP.prompt().contains("矿区") && HTTP.prompt().contains("转生") && HTTP.prompt().contains("计分板"),
                "missing mode/scene guidance");
        HTTP.response = completion("译文");
        equal("译文", REMOTE.translate("Unknown phrase", "en_us", "zh_cn", PRIVATE, PRIVATE));
        check(!HTTP.prompt().contains(PRIVATE), "untrusted context in prompt");
    }

    private static void invalidReplies() throws Exception {
        for (String bad : new String[]{"", "   ", "<think>未结束", "第一行\n第二行", "前\u0000后", "前\u202e后",
                "§c译文", "&k译文", "&#112233译文", "<red>译文", "点 /op", "打开 https://example.org", "译文 ███",
                "译文 {0}", "译文 {#0}", "译文 {99999}", "译文 {who}", "译文 { 0 }", "译文 %name%", "译文 %1$s",
                "译文 ｛0｝", "```译文```", "翻译结果：你好", "抱歉，我无法翻译", "Error: 出错", "Invalid API key",
                "错误 " + KEY, repeat('长', 90)}) {
            equal(null, translate("Hello", bad));
        }
        for (String bad : new String[]{"译文", "译文 {0}{0}", "译文 {00}", "译文 {1}", "译文 {{0}}", "译文 {0}{#0}", "译文 ${0}", "译文 %{0}%", "{0}"}) {
            equal(null, translate("Hello {#0}", bad));
        }
        equal(null, translate("From {#0} to {#1}", "从 {1} 到 {0}"));
        equal(null, translate("§bHello", "你好{0}"));
        for (String finish : new String[]{"length", "content_filter", "tool_calls", "unknown"}) {
            HTTP.response = completion("截断").replace("stop", finish);
            equal(null, REMOTE.translate("Hello", "auto", "zh_cn"));
        }
        HTTP.response = completion("拒绝").replace("\"content\"", "\"refusal\":true,\"content\"");
        equal(null, REMOTE.translate("Hello", "auto", "zh_cn"));
        for (String raw : new String[]{"not json " + PRIVATE, "{\"error\":{\"message\":\"" + PRIVATE + "\"}}",
                "{\"choices\":[],\"message\":\"" + PRIVATE + "\"}", completion("译文") + repeat(' ', 70000)}) {
            HTTP.response = raw;
            failure();
        }
        HTTP.declaredLength = 100000;
        HTTP.response = completion("过大");
        failure();
        HTTP.declaredLength = -1;
    }

    private static void transport() throws Exception {
        for (int status : new int[]{400, 422}) {
            int first = HTTP.requests.size();
            HTTP.statuses.add(status);
            equal("完成", translate("Complete", "完成"));
            equal(first + 2, HTTP.requests.size());
            JsonObject initial = HTTP.requests.get(first), retry = HTTP.requests.get(first + 1);
            check(initial.has("chat_template_kwargs") && !retry.has("chat_template_kwargs"), "wrong fallback request");
            equal(512, initial.get("max_tokens").getAsInt());
            equal(256, retry.get("max_tokens").getAsInt());
            equal(initial.get("messages"), retry.get("messages"));
        }
        int reads = HTTP.read;
        for (int status : new int[]{301, 307, 401, 403, 413, 429, 503, 422}) {
            int before = HTTP.opened;
            if (status == 422) HTTP.statuses.add(400);
            HTTP.statuses.add(status);
            HTTP.retryAfter = status == 429 ? " 47 " : PRIVATE;
            RemoteTranslator.HttpFailure e = (RemoteTranslator.HttpFailure) failure();
            equal(status, e.status);
            equal(status == 429 ? 47 : 0, e.retryAfterSeconds);
            equal(before + (status == 422 ? 2 : 1), HTTP.opened);
        }
        HTTP.statuses.add(429);
        HTTP.retryAfter = ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(120).format(DateTimeFormatter.RFC_1123_DATE_TIME);
        int seconds = ((RemoteTranslator.HttpFailure) failure()).retryAfterSeconds;
        check(seconds > 0 && seconds <= 120, "invalid Retry-After date");
        HTTP.broken = true;
        int calls = HTTP.opened;
        check(!(failure() instanceof RemoteTranslator.HttpFailure), "interpreted socket error text as status");
        equal(calls + 1, HTTP.opened);
        equal(reads, HTTP.read);
        equal(HTTP.opened, HTTP.disconnected);
    }

    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(protocol -> {
            if ("fixture".equals(protocol)) return HTTP;
            if ("http".equals(protocol) || "https".equals(protocol)) throw new AssertionError("network disabled");
            return null;
        });
        privacy();
        formatting();
        invalidReplies();
        transport();
        System.out.println("PASS remote privacy / masks / validation / HTTP compatibility and retry metadata");
    }
}
