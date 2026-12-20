package net.bai.cpi18n;

import cn.comicalpixel.cpi18n.lang.DictionaryFile;
import net.bai.cpi18n.translate.GameTemplates;
import net.bai.cpi18n.translate.ServerProfile;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.Reader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Offline: resources and pure lookups only. No plugin instance, services, shared data or cache. */
public final class PrisonCases {
    public static void main(String[] args) throws Exception {
        Path resources = Paths.get(args[1]);
        YamlConfiguration config;
        try (Reader reader = Files.newBufferedReader(resources.resolve("config.yml"), StandardCharsets.UTF_8)) {
            config = new YamlConfiguration();
            config.load(reader);
        }
        profiles(config);
        upgrade(resources);
        List<Map<?, ?>> rows = config.getMapList("translation.templates");
        GameTemplates game = new GameTemplates(rows);
        allTemplates(game, rows);
        examples(game);
        System.out.println("PASS profiles / 1.5.0 prison module / " + rows.size() + " templates / rank codes and broadcasts");
    }

    private static void profiles(YamlConfiguration config) {
        eq("general", config.getString("translation.server-profile"));
        eq(Collections.emptyList(), ServerProfile.modules(config));
        for (String invalid : new String[]{null, "", "customized", "../prison"}) eq("general", ServerProfile.normalize(invalid));
        for (String profile : Arrays.asList("general", "prison", "bedwars", "skywars", "survival", "custom")) {
            eq(profile, ServerProfile.normalize(" " + profile.toUpperCase(Locale.ROOT) + " "));
        }
        YamlConfiguration settings = new YamlConfiguration();
        String path = "translation.server-profile";
        settings.set(path, " PRISON ");
        eq(Arrays.asList("economy", "enchantments", "prison"), ServerProfile.modules(settings));
        settings.set(path, "bedwars");
        eq(Arrays.asList("pvp", "bedwars"), ServerProfile.modules(settings));
        settings.set(path, "skywars");
        eq(Arrays.asList("pvp", "skywars"), ServerProfile.modules(settings));
        settings.set(path, "survival");
        eq(Arrays.asList("economy", "enchantments"), ServerProfile.modules(settings));
        List<String> manual = Arrays.asList("economy", "pvp", " Economy ");
        settings.set("translation.dictionary.modules", manual);
        for (String id : Arrays.asList(null, "general", "unknown", "custom")) {
            settings.set(path, id);
            eq(Arrays.asList("pvp", "economy"), ServerProfile.modules(settings));
        }
        settings.set(path, "prison");
        eq(Arrays.asList("enchantments", "prison", "pvp", "economy"), ServerProfile.modules(settings));
        eq(manual, settings.getStringList("translation.dictionary.modules"));
    }

    private static void upgrade(Path resources) throws Exception {
        String file = "dictionary/modules/prison.yml";
        Plugin plugin = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> {
                    eq("getResource", method.getName());
                    eq(file, args[0]);
                    return Files.newInputStream(resources.resolve(file));
                });
        YamlConfiguration current;
        try (Reader reader = Files.newBufferedReader(resources.resolve(file), StandardCharsets.UTF_8)) {
            current = DictionaryFile.readTerms(reader);
        }
        // Both keys and English display labels are used as input by game plugins.
        for (String key : current.getKeys(false)) {
            ConfigurationSection row = current.getConfigurationSection(key);
            String display = row.getString("en").toLowerCase(Locale.ROOT);
            for (String locale : Arrays.asList("zh_cn", "zh_tw")) {
                String value = row.getString(locale);
                if (value == null || value.trim().isEmpty()) throw new AssertionError(key + " missing " + locale);
                eq(value, current.getConfigurationSection(display).getString(locale));
            }
        }
        YamlConfiguration legacy = DictionaryFile.empty();
        for (String key : current.getKeys(false)) {
            if (legacy.getKeys(false).size() == 47) break;
            legacy.createSection(key, current.getConfigurationSection(key).getValues(false));
        }
        eq(47, legacy.getKeys(false).size());
        eq("Gang Members", legacy.getConfigurationSection("gang members").getString("en"));
        eq(current.getKeys(false), ServerProfile.upgradeModule(plugin, "prison", legacy).getKeys(false));
        legacy.set("rank", "我的矿阶");
        legacy.getConfigurationSection("prestige").set("zh_tw", "我的轉生");
        YamlConfiguration merged = ServerProfile.upgradeModule(plugin, "prison", legacy);
        eq("我的矿阶", merged.getString("rank"));
        eq("我的轉生", merged.getConfigurationSection("prestige").getString("zh_tw"));
        eq("钥匙搜寻", merged.getConfigurationSection("key finder").getString("zh_cn"));
        eq("雷射", merged.getConfigurationSection("laser").getString("zh_tw"));
        eq(47, legacy.getKeys(false).size());
        eq(legacy, ServerProfile.upgradeModule(plugin, "economy", legacy));
        legacy.set("rank", null);
        legacy.set("local", "自定义");
        eq(legacy, ServerProfile.upgradeModule(plugin, "prison", legacy));
    }

    private static final Pattern SLOT = Pattern.compile("\\{([a-zA-Z][a-zA-Z0-9_]{0,31}|[0-9])\\}");

    private static void allTemplates(GameTemplates game, List<Map<?, ?>> rows) {
        Set<String> sources = new HashSet<>();
        for (Map<?, ?> row : rows) {
            String input = (String) row.get("en");
            Map<String, String> slots = new HashMap<>();
            Matcher matcher = SLOT.matcher(input);
            while (matcher.find()) {
                String token = "{#" + slots.size() + "}";
                eq(null, slots.put(matcher.group(), token));
                input = input.replace(matcher.group(), token);
            }
            if (!sources.add(input.toLowerCase(Locale.ROOT))) throw new AssertionError("duplicate template: " + input);
            for (String locale : Arrays.asList("zh_cn", "zh_tw")) {
                String expected = (String) row.get(locale);
                for (Map.Entry<String, String> slot : slots.entrySet()) expected = expected.replace(slot.getKey(), slot.getValue());
                String actual = game.render(input, locale);
                if (!expected.equals(actual)) throw new AssertionError(input + " -> " + actual + " != " + expected);
            }
        }
    }

    private static void examples(GameTemplates game) {
        eq("你已达到转生{#0}级!", game.render("You have prestiged to level {#0}!", "zh_cn"));
        eq("{#0}已達到轉生{#1}級", game.render("{#0} just prestiged to Prestige {#1}", "zh-TW"));
        eq("你不能在这里挖矿", game.render("You can't mine here", "zh_cn"));
        eq("Mine {#0} will reset in {#1} minutes!", game.render("礦區{#0}將在{#1}分鐘後重置!", "en_us"));
        eq("Your private mine will reset in {#0} seconds", game.render("你的私人矿区将在{#0}秒后重置", "en_gb"));
        eq(null, game.render("You have not prestiged to level {#0}", "zh_cn"));
        eq("你已晋级至B!", game.render("You have successfully ranked up to B!", "zh_cn"));
        eq("你已從§aA§r晉級至§bB§r!", game.render("You ranked up from §aA§r to §bB§r!", "zh_tw"));
        eq("你已晋级至{#0}C", game.render("You ranked up to {#0} C", "zh_cn"));
        eq("矿区A将在{#0}分{#1}秒后重置!", game.render("Mine A resets in {#0}m {#1}s!", "zh_cn"));
        eq("§8[§b{#0}§8] §a礦區Z將在§e{#1}§7秒後重置!", game.render(
                "§8[§b{#0}§8] §aMine Z will reset in §e{#1}§7 seconds!", "zh_tw"));
        eq("[AutoSell] 你出售了{#0}个方块，获得{#1}", game.render("[AutoSell] You sold {#0} block for {#1}", "zh_cn"));
        eq("你挖掘了{#2}个方块，收到了§a{#0}§r{#1}!", game.render(
                "You received §a{#0}§r {#1} for mining {#2} blocks!", "zh_cn"));
        eq("你花費{#2}{#3}將{#0}升至{#1}級", game.render(
                "You have upgraded {#0} to level {#1} for {#2} {#3}", "zh_tw"));
        eq("你的镐子已升至{#0}级", game.render("Your pickaxe levelled up to {#0}", "zh_cn"));
        eq("你还差{#0}才能晋级", game.render("You need {#0} more to rankup", "zh_cn"));
        eq("请等待{#0}分钟后再使用此命令", game.render("Please wait {#0} mins before using this command again", "zh_cn"));
        eq("宝箱将在{#0}秒后补给", game.render("Chests will refill in {#0}s", "zh_cn"));
        eq("{#0}{#1}秒", game.render("{#0} {#1} seconds", "zh_tw"));
        eq("You received {#1} tokens for mining {#0} blocks", game.render("你挖掘了{#0}個方塊，收到了{#1}枚代幣", "en_us"));
        for (String bad : Arrays.asList("You ranked up to Steve", "You ranked up to a", "You ranked up to AB",
                "You ranked up to B or C", "You have not ranked up to Z", "Mine Steve resets in {#0}s",
                "Mine A resets in {#1}s", "[Free text] You ranked up to A", "You received A tokens",
                "[{#0}] You sold {#1} blocks for {#1}", "[Prison] /pay {#0}")) eq(null, game.render(bad, "zh_cn"));
        Map<String, String> override = new HashMap<>();
        override.put("en", "You ranked up to B");
        override.put("zh_cn", "服主的晋级提示");
        GameTemplates custom = new GameTemplates(Collections.singletonList(override));
        eq("服主的晋级提示", custom.render("You ranked up to B", "zh_cn"));
        eq(null, custom.render("You ranked up to A", "zh_cn"));
    }

    private static void eq(Object want, Object actual) {
        if (!Objects.equals(want, actual)) throw new AssertionError("expected [" + want + "], got [" + actual + "]");
    }
}
