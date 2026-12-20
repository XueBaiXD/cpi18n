package cn.comicalpixel.cpi18n.translate;

import cn.comicalpixel.cpi18n.Cpi18n;
import com.google.gson.Gson;
import net.bai.cpi18n.compat.ScoreboardLayout;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;

/** Source fixture only. Queue and remote provider are controlled by the test. */
public final class RealtimeCases {
    /** Exercise the real request/response codec without a socket or a running server. */
    private static final class LocalReplies extends URLStreamHandler {
        int calls;
        String input;
        String result = "远程 {0}";
        String finish = "stop";
        Runnable beforeReply;

        @Override protected HttpURLConnection openConnection(URL url) {
            return new HttpURLConnection(url) {
                final ByteArrayOutputStream body = new ByteArrayOutputStream();
                @Override public void disconnect() {}
                @Override public boolean usingProxy() { return false; }
                @Override public void connect() {}
                @Override public OutputStream getOutputStream() { return body; }
                @Override public int getResponseCode() { return 200; }
                @Override public InputStream getInputStream() {
                    calls++;
                    input = new String(body.toByteArray(), StandardCharsets.UTF_8);
                    if (beforeReply != null) beforeReply.run();
                    String reply = "{\"choices\":[{\"finish_reason\":\"" + finish
                            + "\",\"message\":{\"content\":" + new Gson().toJson(result) + "}}]}";
                    return new ByteArrayInputStream(reply.getBytes(StandardCharsets.UTF_8));
                }
            };
        }
    }

    static void equal(Object want, Object got) {
        if (!want.equals(got)) throw new AssertionError("expected " + want + ", got " + got);
    }
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        File root = new File(args[0]), resources = new File(args[1], "dictionary");
        PlayerNames players = new PlayerNames();
        YamlConfiguration config = new YamlConfiguration();
        Cpi18n plugin = (Cpi18n) Proxy.newProxyInstance(Cpi18n.class.getClassLoader(), new Class<?>[]{Cpi18n.class}, (p,m,a) -> {
            switch (m.getName()) {
                case "getConfig": return config;
                case "getPlayerNames": return players;
                case "getDataFolder": return root;
                case "getResource": return java.nio.file.Files.newInputStream(new File(args[1], (String) a[0]).toPath());
                case "getLogger": return Logger.getLogger("translation-test");
                case "isDebugEnabled": return false;
                default: throw new AssertionError("unexpected Bukkit operation: " + m.getName());
            }
        });
        try (java.io.Reader reader = java.nio.file.Files.newBufferedReader(new File(args[1], "config.yml").toPath(), StandardCharsets.UTF_8)) {
            config.load(reader);
        }
        DictionaryTranslator dict = new DictionaryTranslator(new File(resources,"terms.yml"), new File(resources,"zh_tw.yml"));
        LocalReplies replies = new LocalReplies();
        URL.setURLStreamHandlerFactory(protocol -> "fixture".equals(protocol) ? replies : null);
        RemoteTranslator remote = new RemoteTranslator("fixture://local", "fixture", "", 2000, 128, dict);
        verifyScenes(plugin, config, resources, remote, replies);
        TranslationService service = new TranslationService(plugin, dict, remote, "en_us", 1000, true);
        try {
            org.bukkit.configuration.ConfigurationSection entries;
            try (java.io.Reader rd = java.nio.file.Files.newBufferedReader(new File(resources, "terms.yml").toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                entries = cn.comicalpixel.cpi18n.lang.DictionaryFile.readTerms(rd);
            }
            List<String> failures = new ArrayList<>();
            for (String key : entries.getKeys(false)) {
                String expected = entries.getConfigurationSection(key).getString("zh_cn");
                String translated = service.translate(key, "zh_cn", false);
                if (!expected.equals(translated)) failures.add(key + " -> " + translated + " / " + expected);
                String display = entries.getConfigurationSection(key).getString("en", key);
                String tw = dict.toTraditional(expected);
                String actualTw = service.translate(display, "zh_tw", false);
                if (!tw.equals(actualTw)) failures.add(display + " -> " + actualTw + " / " + tw);
            }
            check(failures.isEmpty(), "glossary: " + failures);
            System.out.println("PASS base glossary -> zh_cn / zh_tw: " + entries.getKeys(false).size() + " rows");
            equal("Welcome Gold_123", service.translate("欢迎Gold_123", "en_us"));
            equal("Sword!", service.translate("剑!", "en_us"));
            equal("Gold_123 joined the game", service.translate("Gold_123加入了游戏", "en_us"));
            config.set("packets.scoreboard.short-terms.zh_cn.Blocks Mined", "挖掘");
            net.bai.cpi18n.compat.BoardLabels labels = new net.bai.cpi18n.compat.BoardLabels(config.getConfigurationSection("packets.scoreboard.short-terms"));
            equal("挖掘§7: §e2,504", labels.match("blocks mined§7: §e2,504", "zh_cn"));
            equal("挖掘", labels.match("Blocks Mined", "zh_cn"));
            check(labels.match("Player: Blocks Mined", "zh_cn") == null, "replaced player field");
            check(labels.match("Blocks Mined", "en_us") == null, "wrong locale");
            service.exemptPlayerText("/shop");
            equal("商店", service.translate("shop", "zh_cn"));
            check(service.containsPlayerText("shop") && service.containsPlayerText("Terry: /shop"), "command echo translated");
            check(!service.containsPlayerText("Visit the shop now"), "slashless command suppressed a server message");
            service.exemptPlayerText("/w");
            check(service.containsPlayerText("Terry: /w"), "short command echo translated");
            equal("AB😀…", TextComponents.limitSubtitle("AB😀XYZ", 2, 4));
            equal("[\"Hello \",\"world\"]", TextComponents.limitSubtitle("[\"Hello   \",\"world\"]", 4, 16));
            service.exemptPlayerChat("Terry", "kill");
            check(!service.containsPlayerText("You killed Gold"), "partial word blocked unrelated kill notice");
            service.exemptPlayerChat("Terry", "Shop");
            equal("商店", service.translate("Shop", "zh_cn"));
            check(service.isPlayerMessage(new TextComponents.Message("{\"text\":\"Terry: Sh\",\"extra\":[\"op\"]}")), "split chat translated");
            check(!service.isPlayerMessage(new TextComponents.Message("[\"Shop\",\" is now open!\"]")), "chat word suppressed announcement");
            check(!service.containsPlayerText("Visit the Shop now"), "chat shield leaked to a system sentence");
            check(service.containsPlayerText("[VIP] <Terry> Shop"), "formatted echo translated");
            service.exemptPlayerChat("Terry", "商店");
            check(!service.containsPlayerText("商店已经开放"), "Han chat shield leaked to another message");
            service.exemptPlayerText("/login password123");
            check(!service.containsPlayerText("/login password123"), "sensitive command retained");
            service.exemptPlayerChat("Terry", "剑");
            check(service.containsPlayerText("Terry: 剑"), "one-character message translated");
            service.exemptPlayerChat("Terry", "hi");
            check(!service.containsPlayerText("Terry this"), "short word matched a substring");
            check(service.containsPlayerText("Terry<hi"), "short message lost");
            check(!service.containsPlayerText("NotTerry: hi"), "sender matched inside a different account");
            equal("钻石", service.translate("Diamond", "zh_cn"));
            equal("玩家列表", service.translate("Player List", "zh_cn"));
            equal("The Bridge", service.translate("The Bridge", "zh_cn"));
            check(!service.prefersRemote("Bow Spleef", "zh_cn"), "mode title went remote");
            equal("附魔之瓶", service.translate("Bottle o' Enchanting", "zh_cn"));
            equal("你的背包已满", service.translate("Your inventory is full", "zh_cn"));
            equal("左键购买", service.translate("Left Click to Buy", "zh_cn"));
            equal("右键出售", service.translate("Right click to sell", "zh_cn"));
            equal("剩余时间", service.translate("Time Left", "zh_cn"));
            equal("已挖掘方块数", service.translate("Blocks Mined", "zh_cn"));
            equal("歡迎來到伺服器", service.translate("Welcome to the server", "zh_tw"));
            equal("Sword", service.translate("剑", "en_us"));
            equal("Diamond加入了游戏", service.translate("Diamond joined the game", "zh_cn"));
            equal("你击杀了 Diamond", service.translate("You killed Diamond", "zh_cn"));
            equal("玩家: Diamond", service.translate("Player: Diamond", "zh_cn"));
            equal("玩家名: gold", service.translate("Player name: gold", "zh_cn"));
            equal("击杀你的玩家： Diamond", service.translate("You were killed by Diamond", "zh_cn"));
            equal("击杀你的玩家： diamond", service.translate("You have been killed by diamond", "zh_cn"));
            equal("Gold 阵亡，击杀者： Apple", service.translate("Gold was killed by Apple", "zh_cn"));
            equal("玩家已离线", service.translate("Player is offline", "zh_cn"));
            equal("§b/msg Gold Hello", service.translate("§b/msg Gold Hello", "zh_cn"));
            equal("欢迎回来, Gold_123!", service.translate("Welcome back, Gold_123!", "zh_cn"));
            equal("Gold_123 加入了游戏", dict.translate("Gold_123 joined the game", "en_us", "zh_cn"));
            equal("§bGold§3_123加入了游戏", service.translate("§bGold§3_123 joined the game", "zh_cn"));
            equal("§b欢迎, §3Sky_Wars42!", service.translate("§bWelcome, §3Sky_Wars42!", "zh_cn"));
            equal("欢迎 %player_name%", service.translate("Welcome %player_name%", "zh_cn"));
            equal("点击 /spawn", service.translate("Click /spawn", "zh_cn"));
            equal("/msg Gold Hello", service.translate("/msg Gold Hello", "zh_cn"));
            equal("商店 https://server.net/shop", service.translate("Shop https://server.net/shop", "zh_cn"));
            equal("Hello", service.translate("Hello", "en_us"));
            equal("玩家: Diamond 加入了游戏", service.translateMixedLocal("玩家: Diamond joined the game", "zh_cn"));
            equal("欢迎, Gold!", service.translateMixedLocal("欢迎, Gold!", "zh_cn"));
            equal("商店: 钻石", service.translateMixedLocal("商店: Diamond", "zh_cn"));
            String field = "{\"text\":\"Player: \",\"extra\":[{\"text\":\"Diamond\",\"color\":\"gold\"}]}";
            equal(field.replace("Player", "玩家"), TextComponents.translateJson(field, t -> service.translate(t, "zh_cn")));
            for (String value : new String[]{"Diamond!", "[Diamond]", "diamond。", "§6Diamond！"}) {
                String formatted = field.replace("Diamond", value);
                equal(formatted.replace("Player", "玩家"), TextComponents.translateJson(formatted, t -> service.translate(t, "zh_cn")));
            }
            equal("[\"Diamond\",\" 加入了游戏\"]", TextComponents.translateJson("[\"Diamond\",\" joined the game\"]", t -> service.translate(t, "zh_cn")));
            equal("[\"Gold\",\"_123\",\" 加入了游戏\"]", TextComponents.translateJson("[\"Gold\",\"_123\",\" joined the game\"]", t -> service.translate(t, "zh_cn")));
            equal("你挖掘了1,024个方块!", service.translate("You mined 1,024 blocks!", "zh_cn"));
            equal("你挖掘了§e128§7個方塊", service.translate("You mined §e128§7 blocks", "zh_tw"));
            equal("You mined 1024 blocks", service.translate("你挖掘了1024个方块", "en_us"));
            equal("你出售了12件物品，获得$8,500.50", service.translate("You sold 12 items for $8,500.50", "zh_cn"));
            equal("你的餘額為$42", service.translate("Your balance is $42", "zh_tw"));
            equal("游戏将在15秒后开始", service.translate("Game starts in 15 seconds", "zh_cn"));
            equal("击杀数:5", service.translate("kills:5", "zh_cn"));
            equal("商店:   123", service.translate("Shop:   123", "zh_cn"));
            equal("商店:   345", service.translate("Shop:   345", "zh_cn"));
            equal("服务器: BW-01", service.translate("Server: BW-01", "zh_cn"));
            equal("minecraft:diamond_sword", service.translate("minecraft:diamond_sword", "zh_cn"));
            check(!service.prefersRemote("You earned 19 coins", "zh_cn"), "local reward went remote");
            String sensitiveExample = "Password: <example987654>";
            check(!service.prefersRemote(sensitiveExample, "zh_cn"), "sensitive value went remote");
            java.util.Map<String,Long> beforePreview = service.stats();
            equal("protected", service.preview(sensitiveExample, "zh_cn").get("reason"));
            equal("你获得了19枚金币", service.preview("You earned 19 coins", "zh_cn").get("result"));
            equal("true", service.preview("visit the uncharted frontiers", "zh_cn").get("remote"));
            equal(beforePreview, service.stats());
            equal(0, replies.calls);
            String split = "{\"text\":\"You mined \",\"extra\":[{\"text\":\"384\",\"color\":\"gold\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/mine\"}},\" blocks\"]}";
            TextComponents.Message styled = new TextComponents.Message(split);
            check(styled.hasTemplate(service, "zh_cn"), "styled amount not recognized");
            equal(split.replace("You mined ", "你挖掘了").replace(" blocks", "个方块"), styled.translate(
                    TextComponents.contextual(service, "zh_cn", value -> { throw new AssertionError("split template sent to fallback"); })));
            String secret = "[\"Password: \",\"hidden\"]";
            equal(secret, TextComponents.translateJson(secret, value -> { throw new AssertionError("split secret exposed"); }));
            players.join("Diamond");
            equal("player", service.preview("Diamond", "zh_cn").get("reason"));
            equal("钻石", service.knownTitle("Diamond", "zh_cn"));
            equal("钻石剑", service.translate("Diamond Sword", "zh_cn"));
            equal("购买钻石", service.translate("Purchase Diamond", "zh_cn"));
            equal("玩家: Diamond", service.translate("Player: Diamond", "zh_cn"));
            equal("你击杀了 Diamond", service.translate("You killed Diamond", "zh_cn"));
            PlayerNames transientNames = new PlayerNames();
            transientNames.setRecentSeconds(0);
            transientNames.join("First");
            check(transientNames.contains("FIRST"), "online player unprotected");
            transientNames.quit("First");
            check(!transientNames.contains("FIRST"), "offline name TTL ignored");
            System.out.println("PASS dynamic config templates / amounts / counts / ID vs. item / preview isolation");
            equal("Diamond", service.translate("Diamond", "zh_cn"));
            equal("点击 Dia§amond!", service.translate("Click Dia§amond!", "zh_cn"));
            equal("你好 dIaMoNd", service.translate("Hello dIaMoNd", "zh_cn"));
            players.quit("Diamond");
            equal("Diamond", service.translate("Diamond", "zh_cn"));
            String json = "{\"translate\":\"chat.type.text\",\"with\":[\"Apple\",\"Hello\"]}";
            equal(json, TextComponents.translateJson(json, value -> "changed"));
            json = "{\"text\":\"Apple\",\"hoverEvent\":{\"action\":\"show_entity\"}}";
            equal(json, TextComponents.translateJson(json, value -> "changed"));
            TextComponents.Message message = new TextComponents.Message("{\"translate\":\"chat.type.text\",\"with\":[\"Apple\"],\"extra\":[\"Shop\"]}");
            check(!message.any("Apple"::equals) && message.any("Shop"::equals), "vanilla arguments were visited");
            check(message.translate(text -> service.translate(text, "zh_cn")).contains("商店"), "vanilla extras not translated");
            equal("\"商店\"", TextComponents.translateJson("\"Shop\"", value -> "商店"));
            equal("{broken", TextComponents.translateJson("{broken", value -> "changed"));
            List<Runnable> work = new ArrayList<>();
            check(service.warmAsync("你好", "en_us", false, work::add).isDone(), "local Chinese to English went remote");
            check(service.warmAsync("Diamond", "zh_cn", false, work::add).isDone(), "player name went remote");
            for (int i = 0; i < 100; i++) {
                CompletableFuture<Void> task = service.warmAsync("Welcome traveler_"+i+" to uncharted frontiers", "zh_cn", false, work::add);
                check(!task.isDone(), "unexpected early return");
            }
            equal(1, work.size());
            equal(0, replies.calls);
            check(service.translate("Welcome traveler_0 to uncharted frontiers", "zh_cn", false).contains("traveler_0"), "local fallback lost ID");
            work.remove(0).run();
            equal(1, replies.calls);
            check(!replies.input.contains("traveler") && replies.input.contains("{0}"), "remote saw the ID");
            equal("远程 traveler_99", service.translate("Welcome traveler_99 to uncharted frontiers", "zh_cn", false));
            equal("远程 Diamond", service.translate("Welcome Diamond to uncharted frontiers", "zh_cn", false));
            service.warmAsync("another uncharted route", "zh_cn", false, r -> { throw new RejectedExecutionException(); });
            service.warmAsync("another uncharted route", "zh_cn", false, work::add);
            equal(1, work.size());
            TextProtection protectedText = TextProtection.prepare("Gold_123 joined", players, dict);
            equal("unchanged", protectedText.restore("缺失", "unchanged"));
            equal("unchanged", protectedText.restore("{#0} {#0}", "unchanged"));
            int calls = replies.calls;
            check(service.clearCache(), "clear failed");
            work.remove(0).run();
            equal(calls, replies.calls);
            service.warmAsync("Welcome traveler_0 to uncharted frontiers", "zh_cn", false, work::add);
            equal(1, work.size());
            replies.beforeReply = () -> check(service.clearCache(), "clear during HTTP");
            work.remove(0).run();
            check(service.prefersRemote("Welcome traveler_1 to uncharted frontiers", "zh_cn"), "late reply revived cleared cache");
            replies.beforeReply = null;
            replies.finish = "length";
            check(remote.translate("unseen text", "en_us", "zh_cn") == null, "truncated response displayed");
            replies.finish = "stop";
            replies.result = "<think>incomplete";
            check(remote.translate("unseen text", "en_us", "zh_cn") == null, "unfinished reply displayed");
            replies.result = "<think>hidden</think>\n译文";
            equal("译文", remote.translate("unseen text", "en_us", "zh_cn"));
            replies.result = "译文 {0} {0}";
            check(remote.translate("hello {#0}", "en_us", "zh_cn") == null, "duplicate marker accepted");
            System.out.println("PASS command echo isolation / subtitle spacing and emoji / remote reply validation");
            equal("商店", service.translate("Shop", "zh_cn"));
            net.bai.cpi18n.FeatureManager features = new net.bai.cpi18n.FeatureManager(plugin);
            check(service.applyTerm(features.saveTerm("SHOP", "交易所")), "apply override");
            equal("交易所", service.translate("Shop", "zh_cn"));
            equal("SHOP", service.translate("交易所", "en_us"));
            equal("交易所!", service.translate("Shop!", "zh_cn"));
            equal("§a交易所", service.translate("§aShop", "zh_cn"));
            equal("交易所", service.translate("S§bhop", "zh_cn"));
            equal("玩家: Shop", service.translate("Player: Shop", "zh_cn"));
            equal("Shop加入了游戏", service.translate("Shop joined the game", "zh_cn"));
            equal("点击 /shop", service.translate("Click /shop", "zh_cn"));
            equal("交易所 https://server.net/shop", service.translate("Shop https://server.net/shop", "zh_cn"));
            equal("/msg Shop Shop", service.translate("/msg Shop Shop", "zh_cn"));
            equal("商店: 交易所", service.translateMixedLocal("商店: Shop", "zh_cn"));
            service.applyTerm(features.saveTerm("Diamond", "宝石"));
            equal("宝石剑", service.translate("Diamond Sword", "zh_cn"));
            equal("购买宝石", service.translate("Purchase Diamond", "zh_cn"));
            equal("玩家: Diamond", service.translate("Player: Diamond", "zh_cn"));
            equal("Diamond", service.translate("Diamond", "zh_cn"));
            service.applyTerm(features.saveTerm("Sky", "天空"));
            service.applyTerm(features.saveTerm("Sky Block", "空岛"));
            equal("空岛", service.translate("SKY  block", "zh_cn"));
            service.applyTerm(features.saveTerm("天坑二区", "Pit 2"));
            equal("天坑二区", service.translate("Pit 2", "zh_cn"));
            equal("Pit 2", service.translate("天坑二区", "en_us"));
            service.applyTerm(features.saveTerm("BedWars_2", "起床二区"));
            equal("起床二区", service.translate("BedWars_2", "zh_cn"));
            service.applyTerm(features.saveTerm("NoDebuff", "药水战"));
            equal("药水战", service.translate("NoDebuff", "zh_cn"));
            check(service.warmAsync("NoDebuff", "zh_cn", false, work::add).isDone(), "operator terms went remote");
            replies.result = "远程 {0}";
            String remoteText = "uncharted location near Shop";
            int beforeChat = replies.calls;
            String immediately = service.translateWithPrefetch(remoteText, "zh_cn", false, work::add);
            check(immediately.contains("交易所"), "first synchronous result lost the glossary");
            equal(beforeChat, replies.calls);
            service.translateWithPrefetch(remoteText, "zh_cn", false, work::add);
            equal(1, work.size());
            work.remove(0).run();
            equal("远程 交易所", service.translate(remoteText, "zh_cn"));
            service.applyTerm(features.saveTerm("Shop", "市集"));
            equal("远程 市集", service.translate(remoteText, "zh_cn"));
            equal("市集", service.translate("Shop", "zh_cn"));
            equal("市集:123", service.translate("shop:123", "zh_cn"));
            equal("minecraft:shop", service.translate("minecraft:shop", "zh_cn"));
            equal("%shop%", service.translate("%shop%", "zh_cn"));
            service.applyTerm(features.saveTerm("SkyBlock", "浮空岛"));
            service.applyTerm(features.saveTerm("Cloud Plaza", "云广场"));
            equal("欢迎 云广场", service.translate("Welcome Cloud Plaza", "zh_cn"));
            equal("gui.shop", service.translate("gui.shop", "zh_cn"));
            System.out.println("PASS live glossary / cache overrides / remote templates / identities");

            ScoreboardLayout oldBoard = new ScoreboardLayout(false, false, 16);
            ScoreboardLayout modern = new ScoreboardLayout(true, true, 16);
            String longText = "0123456789abcde😀xyz";
            String[] parts = oldBoard.team("短", "!", true, t -> longText);
            check(parts[0].length() <= 16 && parts[1].length() <= 16, "legacy field too wide");
            equal(longText + "!", org.bukkit.ChatColor.stripColor(parts[0] + parts[1]));
            check(!Character.isHighSurrogate(parts[0].charAt(parts[0].length() - 1)), "broken surrogate");
            parts = oldBoard.team("§b短", "!", true, t -> "1234567890123§aABCDEF");
            check(!parts[0].endsWith("§"), "split colour code");
            equal("1234567890123ABCDEF!", org.bukkit.ChatColor.stripColor(parts[0] + parts[1]));
            parts = oldBoard.team("短", "!", false, t -> longText);
            equal("短", parts[0]);
            equal("!", parts[1]);
            parts = oldBoard.team("Sky ", "Block", true, t -> service.translate(t, "zh_cn"));
            equal("空岛", parts[0] + parts[1]);
            parts = oldBoard.team("Sky", "Block", true, t -> service.translate(t, "zh_cn"));
            equal("浮空岛", parts[0] + parts[1]);
            String huge = longText + longText;
            parts = oldBoard.team("短", "!", true, t -> huge);
            equal("短!", parts[0] + parts[1]);
            equal("短", oldBoard.display("短", t -> huge));
            equal("  §b" + huge + "  ", modern.display("  §b短  ", t -> t.replace("短", huge)));
            equal(huge, modern.team("短", "!", true, t -> huge)[0]);
            System.out.println("PASS legacy and modern scoreboard text / overflow / player boundary / formatting");
            TranslationCacheFile.write(new File(root, "temp.yml").toPath(), java.util.Collections.singletonMap(
                    TranslationCacheFile.key("zh_cn", "Shop"), "旧的商店"));
            TranslationService disabled = new TranslationService(plugin, null, null, "en_us", 1000, true);
            try {
                equal("Shop", disabled.translate("Shop", "zh_cn"));
                equal("商店 Shop", disabled.translateMixedLocal("商店 Shop", "zh_cn"));
            } finally { disabled.shutdown(); }
            cacheAndThrottle(plugin, dict, remote, replies, root);
            contextualRequests(plugin, config, dict, remote, replies);
            cacheIdentity(root.toPath().resolve("identity"), resources.toPath().getParent(), replies);
            System.out.println("PASS split chat / word boundaries / Chinese spacing / disabled cache / clear during HTTP");
            System.out.println("PASS glossary / names / JSON / masked cache / async deduplication and queue rejection");
        } finally { service.shutdown(); }
    }

    private static void contextualRequests(Cpi18n plugin, YamlConfiguration config, DictionaryTranslator dict,
                                            RemoteTranslator remote, LocalReplies replies) throws Exception {
        String original = "uncharted mystery island", locale = "zh_cn";
        config.set("translation.server-profile", "prison");
        config.set("translation.missing.enabled", true);
        config.set("translation.protected-chat-prefixes", java.util.Collections.singletonList("[Sky Guild]"));
        config.set("translation.remote.prewarm", java.util.Collections.singletonList(original));
        TranslationService svc = new TranslationService(plugin, dict, remote, "en_us", 1000, true, false);
        net.bai.cpi18n.translate.TranslationQueue queue = new net.bai.cpi18n.translate.TranslationQueue();
        java.util.concurrent.ThreadPoolExecutor executor = new java.util.concurrent.ThreadPoolExecutor(
                1, 1, 1, java.util.concurrent.TimeUnit.SECONDS, queue) {
            @Override public void execute(Runnable command) { queue.add(command); }
        };
        try (TranslationService.Scope scope = svc.scope(java.util.UUID.randomUUID(), "prewarm")) {
            check(svc.isPlayerMessage(new TextComponents.Message("[\"[Sky \",\"Guild] Nick: hi\"]")), "split custom channel");
            check(svc.isPlayerMessage(new TextComponents.Message("[Nick -> me] secret")), "private chat without history");
            CompletableFuture<Void> first = svc.warmAsync(original, locale, true, executor);
            Runnable lower = net.bai.cpi18n.translate.TranslationQueue.task("item-lore", () -> {});
            queue.add(lower);
            equal(lower, queue.peek());
            scope.context("window");
            equal(first, svc.warmAsync(original, locale, true, executor));
            equal(1L, svc.stats().get("promoted"));
            replies.result = "神秘岛";
            queue.remove().run();
            equal(lower, queue.remove());
            equal("神秘岛", svc.translate(original, locale));
            check(replies.input.contains("监狱服"), "profile not sent");
            check(svc.removeCached(original, locale), "global prewarm removal");
            scope.context("item-lore");
            CompletableFuture<Void> lore = svc.warmAsync(original, locale, true, executor);
            Runnable normal = net.bai.cpi18n.translate.TranslationQueue.task("item-name", () -> {});
            queue.add(normal);
            equal(normal, queue.peek());
            scope.context("window");
            equal(lore, svc.warmAsync(original, locale, true, executor));
            equal(2, queue.size());
            queue.remove().run();
            check(lore.isDone() && normal == queue.remove(), "live priority not raised above a lower live request");
            String label = "uncharted crystal islands";
            replies.result = "水晶群岛";
            svc.translateWithPrefetch(label, locale, true, executor);
            check(svc.samples().list().isEmpty(), "pending UI phrase was listed as missing");
            queue.remove().run();
            check(replies.input.contains("菜单标题"), "lost prompt scene on worker");
            equal("水晶群岛", svc.translate(label, locale));
            scope.context("item-lore");
            check(svc.prefersRemote(label, locale), "window cache leaked to lore");
            replies.result = "未探索的水晶群岛";
            svc.translateWithPrefetch(label, locale, true, executor);
            queue.remove().run();
            equal("未探索的水晶群岛", svc.translate(label, locale));
            check(replies.input.contains("物品说明"), "missing lore hint");
            check(svc.samples().list().isEmpty(), "successful remote response still missing");
            check(svc.removeCached(label, locale), "scoped eviction failed");
            check(svc.prefersRemote(label, locale), "lore cache survived removal");
            scope.context("window");
            check(svc.prefersRemote(label, locale), "window cache survived removal");
            replies.result = "";
            svc.translateWithPrefetch(label, locale, true, executor);
            queue.remove().run();
            equal(1, svc.samples().list().size());
            svc.applyTerm(new net.bai.cpi18n.translate.CustomTerms.Entry(label, label, "水晶岛", null));
            svc.samples().refresh(svc::isSampleSolved);
            check(svc.samples().list().isEmpty(), "solved term still listed");
            int requests = replies.calls;
            scope.context("item-name");
            TranslationService.View view = new TranslationService.View(), other = new TranslationService.View();
            CompletableFuture<Void> abandoned, shared;
            try (TranslationService.Scope v = svc.viewing(view)) {
                abandoned = svc.warmAsync("discover another island", locale, true, executor);
                shared = svc.warmAsync("discover our new islands", locale, true, executor);
            }
            try (TranslationService.Scope v = svc.viewing(other)) {
                equal(shared, svc.warmAsync("discover our new islands", locale, true, executor));
            }
            view.close();
            view.close();
            check(abandoned.isDone() && !TranslationService.hasNewResult(abandoned) && !shared.isDone(),
                    "closing a view did not cancel exactly its own work");
            equal(1, queue.size());
            equal(requests, replies.calls);
            replies.result = "探索新岛屿";
            queue.remove().run();
            equal(requests + 1, replies.calls);
            equal(1L, svc.stats().get("closedViews"));
            other.close();
            check(TranslationService.hasNewResult(shared), "closing after completion undid a shared result");
            try (TranslationService.Scope v = svc.viewing(view)) {
                check(svc.warmAsync("discover another island", locale, true, executor).isDone() && queue.isEmpty(),
                        "already closed view occupied the queue");
            }
            TranslationService.View inFlight = new TranslationService.View();
            String lateText = "discover distant crystal islands";
            try (TranslationService.Scope v = svc.viewing(inFlight)) {
                replies.beforeReply = inFlight::close;
                CompletableFuture<Void> late = svc.warmAsync(lateText, locale, true, executor);
                queue.remove().run();
                check(late.isDone() && !TranslationService.hasNewResult(late), "closed view notified after HTTP");
            } finally { replies.beforeReply = null; }
            check(svc.prefersRemote(lateText, locale), "closed view left an unusable result");
            CompletableFuture<Void> stale = svc.warmAsync("undiscovered island chain", locale, true, executor);
            queue.discardExpired(System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(2));
            check(queue.isEmpty() && stale.isDone(), "expired job still occupying queue");
            check(svc.stats().get("ready") > 0 && svc.stats().get("expired") > 0, "timing counters");
            net.bai.cpi18n.translate.RemotePolicy rate = new net.bai.cpi18n.translate.RemotePolicy(8);
            check(rate.acquire(true) && rate.acquire(true) && !rate.acquire(true) && rate.acquire(), "prewarm quota");
        } finally {
            executor.shutdownNow();
            svc.shutdown();
        }
        System.out.println("PASS scoped prompts/cache/eviction, ready and miss lifecycle, shared menu jobs, promotion, expiry and quota");
    }

    private static DictionaryTranslator tinyDictionary(String translation) {
        YamlConfiguration terms = new YamlConfiguration();
        terms.set("sapphire.en", "Sapphire");
        terms.set("sapphire.zh_cn", translation);
        return new DictionaryTranslator(terms, new YamlConfiguration());
    }

    private static void cacheIdentity(Path root, Path resources, LocalReplies replies) throws Exception {
        Files.createDirectories(root);
        Path cache = root.resolve("temp.yml");
        YamlConfiguration config = new YamlConfiguration();
        String api = "fixture://guest:hiddenpass@local/secretRoute?access=hiddenQuery";
        String secret = "privateFixtureKey", model = "fixtureModel";
        config.set("translation.remote.api-base", api);
        config.set("translation.remote.model", model);
        config.set("translation.remote.api-key", secret);
        Cpi18n plugin = DictionaryCacheCases.plugin(root, resources, config);
        DictionaryTranslator dict = tinyDictionary("蓝宝石");
        RemoteTranslator remote = new RemoteTranslator(api, model, secret, 2000, 128, dict);
        String text = "uncharted sapphire meadows", other = "uncharted violet islands", locale = "zh_cn";
        Files.write(cache, ("zh_cn:\n  '" + other + "': 旧无来源结果\n").getBytes(StandardCharsets.UTF_8));
        TranslationService seed = new TranslationService(plugin, dict, remote, "en_us", 1000, true);
        try {
            check(seed.prefersRemote(other, locale), "unsigned legacy row was trusted");
            try (TranslationService.Scope scope = seed.scope(null, "window")) {
                seed.translate("Sapphire", locale);
                seed.translate(text, locale);
                seed.translate(other, locale);
                seed.translate("/help", locale);
                seed.preview(other, locale);
                scope.context("item-lore");
                seed.translate(other, locale);
            }
            long[] window = seed.sceneStats().get("window");
            check(java.util.Arrays.equals(new long[]{1, 1, 1}, window), "wrong first lookup classification");
            window[0] = 999;
            equal(1L, seed.sceneStats().get("window")[0]);
            equal(1L, seed.sceneStats().get("item-lore")[2]);
            replies.result = "蓝宝石草原";
            equal(replies.result, seed.translateBlocking(text, locale));
            replies.result = "紫罗兰岛";
            equal(replies.result, seed.translateBlocking(other, locale));
            equal(1L, seed.stats().get("ready"));
            equal(1L, seed.stats().get("partial"));
            equal(2L, seed.stats().get("fallback"));
        } finally { seed.shutdown(); }
        byte[] original = Files.readAllBytes(cache);
        String yaml = new String(original, StandardCharsets.UTF_8);
        for (String sensitive : new String[]{secret, model, "hiddenpass", "secretRoute", "hiddenQuery", "fixture://"})
            check(!yaml.contains(sensitive), "provider details leaked into temp.yml");
        equal(2, TranslationCacheFile.read(cache, 100).fingerprints.size());

        // Rotating the credential or changing a timeout is not a change to the translation.
        config.set("translation.remote.api-key", "rotatedFixtureKey");
        config.set("translation.remote.timeout-ms", 3200);
        TranslationService old = new TranslationService(plugin, dict,
                new RemoteTranslator(api, model, "rotatedFixtureKey", 3200, 128, dict), "en_us", 1000, true);
        try {
            equal("蓝宝石草原", old.translate(text, locale));
            equal("紫罗兰岛", old.translate(other, locale));
            DictionaryTranslator changed = tinyDictionary("青玉");
            TranslationService next = new TranslationService(plugin, changed, remote, "en_us", 1000, true, false);
            try {
                old.transferCacheTo(next);
                check(next.translate(text, locale).contains("青玉") && next.prefersRemote(text, locale),
                        "same-size partial glossary edit hidden by remote cache");
                equal("紫罗兰岛", next.translate(other, locale));
            } finally { next.shutdown(); }
        } finally { old.shutdown(); }
        equal(1, TranslationCacheFile.read(cache, 100).entries.size());
        for (int mode = 0; mode < 5; mode++) {
            config.set("translation.remote.api-base", mode == 1 ? api.replace("secretRoute", "otherRoute") : api);
            config.set("translation.provider", mode == 2 ? "remote" : "hybrid");
            RemoteTranslator provider = new RemoteTranslator(config.getString("translation.remote.api-base"),
                    mode == 0 ? "otherModel" : model, "", 2000, 128, dict);
            TranslationService candidate = new TranslationService(plugin, dict, provider,
                    mode == 3 ? "zh_cn" : "en_us", 1000, mode != 4);
            try {
                check(candidate.prefersRemote(other, locale), "cache crossed configuration " + mode);
            } finally { candidate.discard(); }
        }
        java.util.Map<String,String> row = new java.util.LinkedHashMap<>();
        row.put("en", other);
        row.put("zh_cn", "本地新模板");
        row.put("zh_tw", "本地新模板");
        config.set("translation.templates", java.util.Collections.singletonList(row));
        TranslationService templates = new TranslationService(plugin, dict, remote, "en_us", 1000, true);
        try {
            equal("本地新模板", templates.translate(other, locale));
            replies.result = "新译文";
            equal(replies.result, templates.translateBlocking("unexplored distant meadows", locale));
        } finally { templates.discard(); }
        equal(1, TranslationCacheFile.read(cache, 100).entries.size());
        config.set("translation.templates", null);
        TranslationService pending = new TranslationService(plugin, dict, remote, "en_us", 1000, true);
        try {
            replies.result = "重新翻译草原";
            equal(replies.result, pending.translateBlocking(text, locale));
            Translator broken = (input, from, to) -> {
                if (input.equals(text)) throw new IllegalStateException("fixture: pending row rejected");
                return input;
            };
            TranslationService rejected = new TranslationService(plugin, broken, remote, "en_us", 1000, true, false);
            byte[] baseline = Files.readAllBytes(cache);
            try {
                pending.transferCacheTo(rejected);
                throw new AssertionError("failed pending import committed");
            } catch (IllegalStateException expected) {
                equal(replies.result, pending.translate(text, locale));
            } finally { rejected.discard(); }
            check(java.util.Arrays.equals(baseline, Files.readAllBytes(cache)), "failed import altered disk cache");
            config.set("translation.remote.model", "replacement");
            TranslationService next = new TranslationService(plugin, dict, remote, "en_us", 1000, true, false);
            try {
                pending.transferCacheTo(next);
                check(next.prefersRemote(text, locale) && next.prefersRemote(other, locale),
                        "pending or saved entry relabelled on reload");
            } finally { next.shutdown(); }
        } finally { pending.shutdown(); }
        System.out.println("PASS per-row provider/glossary/config identity, secret-free YAML, discard and per-scene first lookups");
    }

    private static void verifyScenes(Cpi18n plugin, YamlConfiguration config, File resources,
                                     RemoteTranslator remote, LocalReplies replies) throws Exception {
        DictionaryTranslator dict = new DictionaryTranslator(new File(resources, "terms.yml"), new File(resources, "zh_tw.yml"));
        YamlConfiguration upgrade = new YamlConfiguration();
        upgrade.setDefaults(config);
        List<java.util.Map<String,String>> old = new ArrayList<>();
        for (String phrase : new String[]{"You mined {amount} blocks", "You earned {amount} coins", "Your balance is {amount}",
                "You sold {amount} items for {price}", "You reached level {level}", "Game starts in {seconds} seconds",
                "Position in queue: {position}", "{player} joined the game", "{player} left the game"}) {
            for (java.util.Map<?,?> template : config.getMapList("translation.templates")) {
                if (!phrase.equals(template.get("en"))) continue;
                java.util.Map<String,String> row = new java.util.LinkedHashMap<>();
                template.forEach((key, value) -> row.put(key.toString(), value.toString().replace("{price}", "{1}")
                        .replaceAll("\\{[a-z]+\\}", "{0}")));
                old.add(row);
            }
        }
        List<java.util.Map<?,?>> stock150 = new ArrayList<>(config.getMapList("translation.templates").subList(0, 64));
        upgrade.set("translation.templates", stock150);
        equal(config.getMapList("translation.templates"), TranslationService.templateRows(upgrade));
        stock150.set(0, java.util.Collections.singletonMap("en", "Custom template"));
        equal(stock150, TranslationService.templateRows(upgrade));
        equal(9, old.size());
        upgrade.set("translation.templates", old);
        equal(config.getMapList("translation.templates"), TranslationService.templateRows(upgrade));
        old.get(0).put("zh_cn", "挖了{0}块");
        equal(old, TranslationService.templateRows(upgrade));
        upgrade.set("translation.templates", java.util.Collections.emptyList());
        check(TranslationService.templateRows(upgrade).isEmpty(), "explicit opt-out lost");
        String base = "translation.context-terms.";
        config.set(base + "scoreboard.zh_cn.Rank", "矿阶");
        config.set(base + "chat.zh_cn.Rank", "段位");
        config.set(base + "item-lore.zh_cn.Rank", "所需等级");
        config.set(base + "inventory.zh_cn.Rank", "品质");
        config.set(base + "chat.zh_cn.Shop.translate", false);
        config.set("translation.missing.enabled", true);
        config.set("translation.auto-prewarm.enabled", true);
        config.set("translation.auto-prewarm.min-occurrences", 2);
        config.set("translation.remote.max-queue-ms", 100);
        config.set("translation.dictionary.modules", java.util.Arrays.asList("prison", "economy", "enchantments"));
        DictionaryTranslator modules = new DictionaryTranslator(new net.bai.cpi18n.FeatureManager(plugin).loadEffectiveTerms(),
                YamlConfiguration.loadConfiguration(new File(resources, "zh_tw.yml")));
        java.util.UUID viewer = java.util.UUID.randomUUID(), other = java.util.UUID.randomUUID();
        for (DictionaryTranslator current : new DictionaryTranslator[]{dict, modules}) {
            TranslationService service = new TranslationService(plugin, current, remote, "en_us", 1000, true);
            try {
                checkGamePhrases(service);
                equal("段位", service.preview("Rank", "zh_cn", "chat").get("result"));
                equal("Shop", service.preview("Shop", "zh_cn", "chat").get("result"));
                equal("矿阶: 12", service.preview("Rank: 12", "zh_cn", "scoreboard").get("result"));
                equal("品质", service.preview("Rank", "zh_cn", "window").get("result"));
                equal("所需等级", service.preview("Rank", "zh_cn", "item-lore").get("result"));
                equal("玩家: Rank", service.preview("Player: Rank", "zh_cn", "chat").get("result"));
                equal("/msg Rank Hello", service.preview("/msg Rank Hello", "zh_cn", "chat").get("result"));
                service.exemptPlayerCommand(viewer, "/shop");
                try (TranslationService.Scope chat = service.scope(viewer, "chat")) {
                    check(service.containsPlayerText("shop"), "lost sender's slashless echo");
                }
                try (TranslationService.Scope chat = service.scope(other, "chat")) {
                    check(!service.containsPlayerText("shop"), "command shield leaked to other viewer");
                    check(service.containsPlayerText("Terry: /shop"), "lost full command echo");
                }
                service.exemptLegacy(viewer, "§bShop");
                service.exemptLine(viewer, "§bYour §3answer");
                TextComponents.Message answer = new TextComponents.Message("[\"Your \",\"answer\"]");
                try (TranslationService.Scope scope = service.scope(viewer, "window")) {
                    equal("Shop", service.translate("Shop", "zh_cn"));
                    check(service.isPlayerMessage(answer), "split local message translated");
                    try (TranslationService.Scope ignored = service.scope(other, "window")) {
                        equal("商店", service.translate("Shop", "zh_cn"));
                        check(!service.isPlayerMessage(answer), "recipient's exemption leaked");
                    }
                    equal("Shop", service.translate("Shop", "zh_cn"));
                    service.forget(viewer);
                    equal("商店", service.translate("Shop", "zh_cn"));
                    scope.context("chat");
                    service.translate("uncharted mystery area", "zh_cn");
                    scope.context("item-lore");
                    service.translate("Reward progress 23", "zh_cn");
                    service.translate("uncharted mystery area", "zh_cn");
                    service.translate("uncharted mystery area", "zh_cn");
                }
                boolean found = false;
                for (net.bai.cpi18n.translate.UiSamples.Row row : service.samples().list()) {
                    check(!row.text.contains("23") && !row.context.equals("chat"), "unsafe observation");
                    if (row.text.equals("uncharted mystery area")) found = row.count >= 2 && row.context.equals("item-lore");
                }
                check(found && !service.samples().prewarm().isEmpty(), "missing or warm UI sample not captured");
                service.samples().clear();
                List<Runnable> pending = new ArrayList<>();
                CompletableFuture<Void> late = service.warmAsync("uncharted mystery area", "zh_cn", true, pending::add);
                Thread.sleep(125);
                pending.get(0).run();
                check(late.isDone() && !TranslationService.hasNewResult(late), "stale future not completed safely");
                equal(1L, service.stats().get("expired"));
                CompletableFuture<Void> obsolete = service.warmAsync("visit the hidden bazaar", "zh_cn", true, pending::add);
                service.applyTerm(new net.bai.cpi18n.translate.CustomTerms.Entry("hidden bazaar", "Hidden Bazaar", "秘市", null));
                check(obsolete.isDone(), "invalidated job kept a pending waiter");
                pending.get(1).run();
                check(obsolete.isDone() && !TranslationService.hasNewResult(obsolete), "old key repopulated on term change");
                equal("秘市", service.translate("Hidden Bazaar", "zh_cn"));
                equal(0, replies.calls);
            } finally { service.shutdown(); }
        }
        net.bai.cpi18n.translate.TranslationQueue queue = new net.bai.cpi18n.translate.TranslationQueue();
        StringBuilder sequence = new StringBuilder();
        for (String context : new String[]{"prewarm", "item-lore", "chat", "window", "item-name"}) {
            queue.add(net.bai.cpi18n.translate.TranslationQueue.task(context, () -> sequence.append(context).append(' ')));
        }
        while (!queue.isEmpty()) queue.remove().run();
        equal("chat window item-name item-lore prewarm ", sequence.toString());
        int[] drops = {0};
        queue.add(new net.bai.cpi18n.translate.TranslationQueue.Task("prewarm", () -> {}, 0, null, () -> drops[0]++));
        for (int i = 1; i < 512; i++) check(queue.offer(net.bai.cpi18n.translate.TranslationQueue.task("chat", () -> {})),
                "live reserve exhausted early");
        check(queue.offer(net.bai.cpi18n.translate.TranslationQueue.task("window", () -> {}))
                && queue.size() == 512 && drops[0] == 1, "saturated queue retained prewarm over live request");
        check(!queue.offer(net.bai.cpi18n.translate.TranslationQueue.task("prewarm", () -> {})), "unbounded queue");
        config.set("translation.context-terms", null);
        config.set("translation.dictionary.modules", null);
        config.set("translation.missing.enabled", false);
        config.set("translation.auto-prewarm.enabled", false);
        config.set("translation.remote.max-queue-ms", 5000);
        System.out.println("PASS gameplay phrases with/without modules / scoped overrides / recipient isolation / samples / priority and expiry");
    }

    private static void checkGamePhrases(TranslationService service) {
        String[][] cases = {
            {"You do not have enough money to rank up!", "你的余额不足，无法晋级!"},
            {"Your private mine will reset in 30 seconds.", "你的私人矿区将在30秒后重置."},
            {"You received 3x Diamond Pickaxe", "你收到了3把钻石镐"},
            {"Steve has reached Prestige 5!", "Steve已达到转生5级!"},
            {"You need 1,500 more coins", "你还需要1,500枚金币"},
            {"Click here to claim your daily reward!", "点击这里领取每日奖励!"}
        };
        for (String[] row : cases) {
            equal(row[1], service.translate(row[0], "zh_cn"));
            check(!service.prefersRemote(row[0], "zh_cn"), "gameplay prompt requested HTTP: " + row[0]);
        }
    }

    private static void cacheAndThrottle(Cpi18n plugin, DictionaryTranslator dict, RemoteTranslator remote,
                                         LocalReplies replies, File root) throws Exception {
        net.bai.cpi18n.translate.RemotePolicy rate = new net.bai.cpi18n.translate.RemotePolicy(2);
        check(rate.acquire() && rate.acquire() && !rate.acquire() && rate.cooldown() > 0, "minute budget");
        rate = new net.bai.cpi18n.translate.RemotePolicy(32);
        equal(2, rate.fail("unknown", 503, 0));
        equal(4, rate.fail("unknown", 503, 0));
        check(rate.recentlyMissed("unknown") && rate.cooldown() == 0, "per-key backoff");
        equal(8, rate.fail("unknown", 503, 0));
        check(rate.cooldown() > 0 && !rate.acquire(), "provider circuit");
        equal(45, rate.fail("other", 429, 45));
        check(rate.cooldown() >= 44, "retry-after");
        equal(300, rate.fail("forbidden", 403, 0));
        check(rate.cooldown() >= 299, "auth circuit");
        java.nio.file.Path path = new File(root, "temp.yml").toPath();
        String key = TranslationCacheFile.key("zh_cn", "unfamiliar location");
        TranslationCacheFile.write(path, java.util.Collections.singletonMap(key, "过期"), java.util.Collections.singletonMap(key, 1L));
        String sentence = "uncharted island number 123";
        TranslationService first = new TranslationService(plugin, dict, remote, "en_us", 1000, true);
        TranslationService second = new TranslationService(plugin, dict, remote, "en_us", 1000, true, false);
        try {
            equal(0L, first.stats().get("entries"));
            replies.result = "未知岛屿 {0}";
            int start = replies.calls;
            List<CompletableFuture<Void>> jobs = new ArrayList<>();
            List<Runnable> queued = new ArrayList<>();
            first.translateWithPrefetch(sentence, "zh_cn", true, queued::add, jobs::add);
            first.translateWithPrefetch("uncharted island number 456", "zh_cn", true, queued::add, jobs::add);
            equal(1, queued.size());
            equal(2, jobs.size());
            equal(jobs.get(0), jobs.get(1));
            check(!TranslationService.hasNewResult(jobs.get(0)), "inventory refresh before reply");
            queued.remove(0).run();
            check(TranslationService.hasNewResult(jobs.get(0)), "inventory not notified of successful translation");
            equal(start+1, replies.calls);
            check(!replies.input.contains("123"), "amount leaked");
            equal("未知岛屿 456", first.translate("uncharted island number 456", "zh_cn"));
            first.exemptPlayerChat("Terry", "Hello there");
            first.transferCacheTo(second);
            check(second.containsPlayerText("Terry: Hello there"), "lost chat guard during reload");
            equal("未知岛屿 123", second.translate(sentence, "zh_cn"));
            equal(1, TranslationCacheFile.read(path,100).entries.size());
            check(second.removeCached("uncharted island number 999", "zh_cn"), "cannot evict masked cache");
            equal(0, TranslationCacheFile.read(path,100).entries.size());
            check(second.prefersRemote(sentence,"zh_cn"), "removed result retained");
            replies.beforeReply = () -> check(second.removeCached(sentence, "zh_cn"), "in-flight eviction");
            CompletableFuture<Void> removed = second.warmAsync(sentence, "zh_cn", true, Runnable::run);
            check(!TranslationService.hasNewResult(removed), "removed result triggered inventory refresh");
            check(second.prefersRemote(sentence, "zh_cn"), "late reply revived a removed entry");
        } finally {
            replies.beforeReply = null;
            first.shutdown();
            second.shutdown();
        }
        equal(0, TranslationCacheFile.read(path, 100).entries.size());
        System.out.println("PASS remote backoff / 429 / 403 / expiry / masked amounts / delete / reload / late response");
    }
}
