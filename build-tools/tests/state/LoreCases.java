package net.bai.cpi18n;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.bai.cpi18n.compat.LoreLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Offline Java 8 cases. A callback invocation counts as a possible remote request, including misses. */
public final class LoreCases {
    private static final String KEY = "Use this key to open the gate.";
    private static final List<String> GREY = Collections.unmodifiableList(Arrays.asList(
            "§7Use this key to", "§7open the gate."));
    private static final Function<String, String> NEVER = text -> {
        throw new AssertionError("Unexpected lookup: [" + text + "]");
    };

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected [" + expected + "], got [" + actual + "]");
    }

    private static void unchanged(List<String> input, List<String> output) {
        if (output != input) throw new AssertionError("Expected original list, got " + output);
    }

    private static List<String> once(List<String> input, String key, String translation, int width) {
        List<String> calls = new ArrayList<>();
        List<String> result = LoreLayout.translate(input, text -> {
            calls.add(text);
            return translation;
        }, width);
        equal(Collections.singletonList(key), calls);
        return result;
    }

    private static void separate(List<String> input, String... keys) {
        List<String> calls = new ArrayList<>();
        unchanged(input, LoreLayout.translate(input, text -> {
            calls.add(text);
            return text;
        }, 32));
        equal(Arrays.asList(keys), calls);
    }

    private static void prose() {
        String zh = "使用这把钥匙打开大门。";
        equal(Arrays.asList("§7使用这把", "§7钥匙打开", "§7大门。"), once(GREY, KEY, zh, 8));
        equal(Arrays.asList("§7使用这把钥匙", "§7打开大门。"), once(GREY, KEY, zh, 0));
        equal(Collections.singletonList("§7" + zh), once(GREY, KEY, zh, 24));
        equal(Arrays.asList("§7Use this key to", "§7open the gate."), GREY);

        List<String> three = Arrays.asList("§b§lA key that§r", "§b§lcan unlock the§r", "§b§lgate of dawn.§r");
        equal(Arrays.asList("§b§l黎明§r", "§b§l之门§r"), once(three, "A key that can unlock the gate of dawn.", "黎明之门", 6));
        List<String> chinese = Arrays.asList("&7这是一把能够打开", "&7古老大门的钥匙。");
        equal(Arrays.asList("&7A magic key", "&7for the gate."), once(chinese,
                "这是一把能够打开古老大门的钥匙。", "A magic key for the gate.", 11));

        equal(Collections.singletonList("打开宝箱"), once(Arrays.asList("This key can open", "the treasure chest."),
                "This key can open the treasure chest.", "打开宝箱", 20));
        String rgb = "§x§1§2§3§a§b§c";
        equal(Collections.singletonList(rgb + "开门"), once(Arrays.asList(rgb + "Use this key to", rgb + "open the gate."), KEY, "开门", 8));
        equal(Collections.singletonList("§7iiii iiii"), once(GREY, KEY, "iiii iiii", 4));
        equal(Arrays.asList("§7WWWW", "§7WWWW"), once(GREY, KEY, "WWWW WWWW", 4));
        equal(Arrays.asList("§7甲乙e\u0301丙", "§7👩‍🚀丁", "§7🇨🇳戊。"), once(GREY, KEY, "甲乙e\u0301丙👩‍🚀丁🇨🇳戊。", 8));
        equal(Collections.singletonList("§7整行译文不重新排版"), once(Collections.singletonList("§7Title"), "Title", "整行译文不重新排版", 4));
    }

    private static void barriers() {
        List<String> fixed = Arrays.asList(null, "", " ", "§r", "§7  §r", "§8-----", "§7[§a███§8░░] 60%",
                "§b||||", "§aIIII§7IIII", "§b/home", "§7%player_name%", "{item}", "{\"text\":\"/warp shop\"}",
                "{\"translate\":\"item.minecraft.diamond\"}", "{\"text\":");
        unchanged(fixed, LoreLayout.translate(fixed, NEVER, 20));
        String a = "Use this key to", b = "open the gate.";
        separate(Arrays.asList("§7" + a, "§b" + b, "§7" + a, "§7§l" + b), a, b, a, b);
        separate(Arrays.asList(a, "", b, a, "§8━━━", b, a, "§a████", b, a, "/help", b), a, b, a, b, a, b, a, b);
        separate(Arrays.asList(a, "§7Damage: §c+12", b, a, "§7Open §bthe gate."), a, "Damage", b, a, "Open §bthe gate.");
        separate(Arrays.asList("Right click to", "open the gate.", "A lost key.", "from the dungeon.", "Dungeon Key", "of the ancients.",
                "稀有物品", "不可交易"), "Right click to", "open the gate.", "A lost key.", "from the dungeon.", "Dungeon Key", "of the ancients.", "稀有物品", "不可交易");
        separate(Arrays.asList(a, "click to purchase", "Price: 10", "Durability 20%"), a, "click to purchase", "Price", "Durability");

        separate(Arrays.asList("这是一把古老的剑", "这是一把新的弓。"), "这是一把古老的剑", "这是一把新的弓。");
        List<String> title = Collections.singletonList("Title");
        unchanged(title, once(title, "Title", "{\"text\":\"unexpected\"}", 20));
        List<String> attribute = Collections.singletonList("§7Damage: §c+12");
        unchanged(attribute, LoreLayout.translate(attribute, s -> "伤害: §b+12", 20));
        unchanged(attribute, LoreLayout.translate(attribute, s -> "伤害: §c+99", 20));
        equal(Collections.singletonList("§7伤害: §c+12"), LoreLayout.translate(attribute, s -> s.replace("Damage", "伤害"), 20));
        List<String> mixed = Arrays.asList("§bTitle", "", GREY.get(0), GREY.get(1), "§8━━━", "§6/home");
        equal(Arrays.asList("§b标题", "", "§7开门", "§8━━━", "§6/home"), LoreLayout.translate(mixed,
                text -> KEY.equals(text) ? "开门" : "标题", 20));
    }

    private static void fragments() {
        List<String> input = Arrays.asList("[Legendary]", "§7★ Legendary ★", "§bProgress |||", "§7Type /spawn now",
                "§7Progress: [§a███§8░░] 60% §fComplete", "{item} costs §6-$1,250.50 §7coins",
                "Owner: %player_name%  •  Level: {level}  •  Rank: <rank>", "§fUse /warp shop to travel",
                "§bTimer: 00:01:23 §8| §aHealth +12.5% §c❤ 10/20", "§7Buy x64 for ${amount}",
                "[§a▰▰§8▱] 5/10 » Next", "§bVisit https://example.net/shop?x=5", "§7👩‍🚀 Mission ✦ %1$s");
        List<String> expected = Arrays.asList("[传说]", "§7★ 传说 ★", "§b进度 |||", "§7输入 /spawn 现在",
                "§7进度: [§a███§8░░] 60% §f完成", "{item} 需要 §6-$1,250.50 §7金币",
                "拥有者: %player_name%  •  等级: {level}  •  段位: <rank>", "§f使用 /warp shop 传送",
                "§b计时: 00:01:23 §8| §a生命 +12.5% §c❤ 10/20", "§7购买 x64 花费 ${amount}",
                "[§a▰▰§8▱] 5/10 » 下一个", "§b访问 https://example.net/shop?x=5", "§7👩‍🚀 任务 ✦ %1$s");
        List<String> keys = Arrays.asList("Legendary", "Progress", "Type", "now", "Complete", "costs", "coins", "Owner",
                "Level", "Rank", "Use", "to travel", "Timer", "Health", "Buy", "for", "Next", "Visit", "Mission");
        List<String> values = Arrays.asList("传说", "进度", "输入", "现在", "完成", "需要", "金币", "拥有者", "等级", "段位",
                "使用", "传送", "计时", "生命", "购买", "花费", "下一个", "访问", "任务");
        Function<String, String> local = key -> {
            if (!keys.contains(key)) throw new AssertionError("Exposed token: " + key);
            return values.get(keys.indexOf(key));
        };
        equal(expected, LoreLayout.translate(input, local, 4));
        equal(expected, LoreLayout.translateLines(input, local));
        equal(Collections.singletonList("§b任务"), once(Collections.singletonList("§bi18n:lore.mission"),
                "i18n:lore.mission", "任务", 12));
        equal(Collections.singletonList("§7使用 /warp §eshop §7传送"), LoreLayout.translateLines(
                Collections.singletonList("§7Use /warp §eshop §7to travel"), local));
        equal(Collections.singletonList("§7进度 §aII§8II 50%"), LoreLayout.translateLines(
                Collections.singletonList("§7Progress §aII§8II 50%"), local));
        separate(Arrays.asList("[Legendary]", "§7Progress [§a██§8░░] 50%", "§7Type /spawn now"),
                "Legendary", "Progress", "Type", "now");
        List<String> protectedOnly = Arrays.asList("%player_name%", "§e{item}", "${amount}", "<player>", "10/12",
                "§7[§a███§8░░] 60%", "§a+1,000.50%", "§7/warp shop", "§7✦  🎉  §8━━━", "§f01:20:30 | 5m10s",
                "§7/login example", "§a/warp §eshop", "§b/传送", "{\"text\":", "[broken");
        unchanged(protectedOnly, LoreLayout.translateLines(protectedOnly, NEVER));
        for (String bad : Arrays.asList("新值 /help", "新值 §a", "新值 100", "新值 %other%", "新值 █", "新值\n")) {
            List<String> original = Collections.singletonList("§7Cost: §a%value%");
            unchanged(original, LoreLayout.translate(original, s -> bad, 20));
        }
        equal(Collections.singletonList("§7Cost: §a%value% §7金币"), LoreLayout.translateLines(
                Collections.singletonList("§7Cost: §a%value% §7coins"), s -> {
                    if (s.equals("Cost")) throw new IllegalStateException("miss");
                    return local.apply(s);
                }));
    }

    private static void localFallback() {
        List<String> calls = new ArrayList<>(), local = new ArrayList<>();
        Function<String, String> offline = key -> {
            local.add(key);
            return key.equals("Use this key to") ? "使用钥匙" : "打开大门。";
        };
        for (String miss : Arrays.asList(null, KEY, "§b坏值", "非常非常非常非常非常非常非常非常长的翻译")) {
            calls.clear();
            local.clear();
            equal(Arrays.asList("§7使用钥匙", "§7打开大门。"), LoreLayout.translate(GREY, key -> {
                calls.add(key);
                return miss;
            }, 2, offline));
            equal(Collections.singletonList(KEY), calls);
            equal(Arrays.asList("Use this key to", "open the gate."), local);
        }
        equal(Collections.singletonList("§7开门"), LoreLayout.translate(GREY, s -> "开门", 20, NEVER));
        equal(Arrays.asList("§7使用钥匙", "§7open the gate."), LoreLayout.translate(GREY,
                s -> { throw new IllegalArgumentException(); }, 20, s -> s.startsWith("Use") ? "使用钥匙" : "§c不安全"));
        calls.clear();
        Function<String, String> remote = key -> { calls.add(key); return key; };
        unchanged(GREY, LoreLayout.translate(GREY, remote, 4, remote));
        equal(Collections.singletonList(KEY), calls);
        equal(Arrays.asList("§7使用钥匙", "§7打开大门。"), LoreLayout.translateLines(GREY, offline));
    }

    private static JsonElement json(String value) {
        return new JsonParser().parse(value);
    }

    private static void components() {
        String a = "Use this key to", b = "open the gate.";
        String left = "{\"text\":\"" + a + "\",\"color\":\"gray\",\"italic\":false}";
        String right = "{\"italic\":false,\"color\":\"gray\",\"text\":\"" + b + "\"}";
        List<String> result = once(Arrays.asList(left, right), KEY, "古老大门的钥匙。", 6);
        equal(3, result.size());
        StringBuilder text = new StringBuilder();
        for (String value : result) {
            JsonObject row = json(value).getAsJsonObject();
            text.append(row.remove("text").getAsString());
            equal(json("{\"color\":\"gray\",\"italic\":false}"), row);
        }
        equal("古老大门的钥匙。", text.toString());
        String quoted = "A \"key\" \\ opens the gate.";
        List<String> strings = once(Arrays.asList("\"" + a + "\"", "\"" + b + "\""), KEY, quoted, 40);
        equal(1, strings.size());
        equal(quoted, json(strings.get(0)).getAsString());
        separate(Arrays.asList(left, right.replace("gray", "gold")), a, b);
        separate(Arrays.asList(left, right.replace("false", "true")), a, b);
        separate(Arrays.asList(a, "\"" + b + "\""), a, b);
        separate(Arrays.asList("[" + left + "]", "[" + right + "]"), a, b);

        // Identical click/hover data on both rows must not make them safe to duplicate or reflow.
        String events = ",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/warp gate\"},"
                + "\"hoverEvent\":{\"action\":\"show_text\",\"contents\":{\"text\":\"Keep this\"}}}";
        String clickA = left.substring(0, left.length() - 1) + events;
        String clickB = right.substring(0, right.length() - 1) + events;
        List<String> calls = new ArrayList<>();
        List<String> interactive = LoreLayout.translate(Arrays.asList(clickA, clickB), s -> {
            calls.add(s);
            return a.equals(s) ? "使用钥匙" : "打开大门。";
        }, 4);
        equal(Arrays.asList(a, b), calls);
        equal(2, interactive.size());
        equal(json(clickA.replace(a, "使用钥匙")), json(interactive.get(0)));
        equal(json(clickB.replace(b, "打开大门。")), json(interactive.get(1)));
        String mixed = "{\"text\":\"Price: %player_\",\"extra\":[{\"text\":\"name%\",\"color\":\"blue\"},"
                + "{\"text\":\" 10/20 ★ Coins\"}]" + events;
        calls.clear();
        String rendered = LoreLayout.translate(Collections.singletonList(mixed), s -> {
            calls.add(s);
            return s.equals("Price") ? "价格" : "金币";
        }, 4).get(0);
        equal(Arrays.asList("Price", "Coins"), calls);
        equal(json(mixed.replace("Price", "价格").replace("Coins", "金币")), json(rendered));
        String args = "[\"Use /warp \", {\"text\":\"shop\"}, \" to travel\"]";
        separate(Collections.singletonList(args), "Use", "to travel");
        separate(Collections.singletonList("[\"Use /home \", {\"text\":\"Diamond\"}, \" for travel\"]"), "Use", "for travel");
        // A private command suppresses lookups on the entire line, even the preceding help label.
        separate(Collections.singletonList("[\"Use /msg \", {\"text\":\"Diamond\"}, \" to travel\"]"));
        List<String> fallback = LoreLayout.translate(Arrays.asList(left, right), s -> s, 12,
                s -> s.equals(a) ? "使用钥匙" : null);
        equal(json(left.replace(a, "使用钥匙")), json(fallback.get(0)));
        equal(right, fallback.get(1));
        // Unlike separate rows, adjacent extra nodes have no implicit space. Keep a real word boundary.
        String extra = "{\"text\":\"\",\"extra\":[" + clickA.replace(a, a + " ") + "," + right + "]}";
        equal(json(extra.replace(a, "使用钥匙")), json(LoreLayout.translate(Collections.singletonList(extra),
                s -> a.equals(s) ? "使用钥匙" : s, 4).get(0)));
    }

    private static void failures() {
        for (String bad : Arrays.asList(null, KEY, "  " + KEY + " ", "", "   ", "§a", "&b译文", "坏\uD83D", "a\nb", "a\rb", "/home",
                "很长很长很长很长很长很长很长很长很长很长很长很长很长很长很长很长很长很长很长很长")) {
            unchanged(GREY, once(GREY, KEY, bad, 8));
        }
        List<String> calls = new ArrayList<>();
        unchanged(GREY, LoreLayout.translate(GREY, s -> {
            calls.add(s);
            throw new IllegalArgumentException("callback failed");
        }, 20));
        equal(Collections.singletonList(KEY), calls);
        List<String> full = new ArrayList<>(GREY);
        full.addAll(Collections.nCopies(254, ""));
        unchanged(full, once(full, KEY, "一二三四五六七八九十甲乙丙丁戊己", 8));
    }

    private static void shopItems() {
        List<String> source = Arrays.asList(
                "§7Price:§e$1,234.50§6M§r",
                "§7Durability: §a125§8/§b500 §fRemaining",
                "§7Owner: §bMine§aCrafter42",
                "§7Cooldown: §e250§7ms  §8|  §fTime: §a1§7h §b05§7m",
                "§7Item: §fminecraft:diamond_sword",
                "§a§lPurchase§r", "§7Price:500", "§7Price: §e1.5T");
        List<String> expected = Arrays.asList(
                "§7价格:§e$1,234.50§6M§r",
                "§7耐久: §a125§8/§b500 §f剩余",
                "§7拥有者: §bMine§aCrafter42",
                "§7冷却: §e250§7ms  §8|  §f时间: §a1§7h §b05§7m",
                "§7物品: §fminecraft:diamond_sword",
                "§a§l购买§r", "§7价格:500", "§7价格: §e1.5T");
        List<String> keys = Arrays.asList("Price", "Durability", "Remaining", "Owner", "Cooldown", "Time", "Item", "Purchase");
        List<String> words = Arrays.asList("价格", "耐久", "剩余", "拥有者", "冷却", "时间", "物品", "购买");
        Function<String,String> lookup = key -> {
            if (!keys.contains(key)) throw new AssertionError("unexpected fragment " + key);
            return words.get(keys.indexOf(key));
        };
        equal(expected, LoreLayout.translateLines(source, lookup));
        equal(expected, LoreLayout.translate(source, lookup, 8));
        List<String> fixed = Arrays.asList("§a1.5§6M", "§e15§7ms", "§fMine§bCrafter42", "§bplayer_01", "§7%user_§aname%");
        unchanged(fixed, LoreLayout.translateLines(fixed, NEVER));

        List<String> prompt = Collections.singletonList("§7Click to §aPurchase");
        unchanged(prompt, LoreLayout.translateLines(prompt, key -> "§a点击购买")); // lost first colour range
        List<String> calls = new ArrayList<>();
        equal(Collections.singletonList("§7点击 §a购买"), LoreLayout.translate(prompt, key -> {
            calls.add(key);
            return "点击购买"; // a bad whole-sentence translation must not flatten the highlights
        }, 12, key -> "Click to".equals(key) ? "点击" : lookup.apply(key)));
        equal(Collections.singletonList("Click to §aPurchase"), calls);
        separate(Arrays.asList("Buy this item for", "the current price."), "Buy this item for", "the current price.");
    }

    public static void main(String[] args) {
        prose();
        barriers();
        components();
        fragments();
        localFallback();
        failures();
        shopItems();
        System.out.println("PASS lore prose / style barriers / JSON interactions / widths / lookup budgets");
    }
}
