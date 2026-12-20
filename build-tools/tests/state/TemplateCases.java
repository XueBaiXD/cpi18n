package net.bai.cpi18n;

import cn.comicalpixel.cpi18n.translate.DictionaryTranslator;
import java.io.File;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.bai.cpi18n.translate.GameTemplates;
import org.bukkit.configuration.file.YamlConfiguration;

/** Offline tests at the marker boundary; RealtimeCases exercises protection and restoration. */
public final class TemplateCases {
    public static void main(String[] args) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        try (Reader reader = Files.newBufferedReader(Paths.get(args[1], "config.yml"), StandardCharsets.UTF_8)) {
            config.load(reader);
        }
        GameTemplates game = new GameTemplates(config.getMapList("translation.templates"));
        expect(game, "zh_cn", "你的余额不足，无法晋级!", "You do not have enough money to rank up!",
                "You don't have enough money to rank-up!", "You don’t have enough money to rankup!");
        expect(game, "zh_cn", "点击这里领取每日奖励!", "Click here to claim your daily reward!",
                "CLICK HERE TO CLAIM YOUR DAILY REWARDS!");
        expect(game, "zh_tw", "§a點擊這裡領取每日獎勵！§r", "§aClick here to claim your daily reward！§r");
        expect(game, "zh_cn", "你的余额不足，无法{#0}!", "You do not have enough money to {#0}!");
        expect(game, "zh_cn", "你的{#0}不足，无法{#1}!", "You do not have enough {#0} to {#1}!");
        expect(game, "zh_cn", "点击这里领取{#0}!", "Click here to claim your {#0}!");
        expect(game, "en_us", "Click here to claim your daily reward!", "点击这里领取每日奖励!");
        expect(game, "zh_cn", null, "You have enough money to rank up!", "Do not click here to claim your daily reward!");
        expect(game, "zh_cn", "你的私人矿区将在{#0}秒后重置.", "Your private mine will reset in {#0} seconds.");
        expect(game, "zh_cn", "你的{#0}将在{#1}秒后重置.", "Your {#0} will reset in {#1} seconds.");
        expect(game, "zh_cn", "你还需要{#0}枚金币", "You need {#0} more coins", "You need {#0} more coin");
        expect(game, "zh_tw", "你還需要{#0}{#1}", "You need {#0} more {#1}");
        expect(game, "zh_cn", "你获得了{#0}枚金币!", "You have earned {#0} coins!", "You've earned {#0} coin!");
        expect(game, "zh_tw", "你挖掘了{#0}個方塊。", "You mined {#0} block。", "You have mined {#0} blocks。");
        expect(game, "zh_cn", "游戏将在{#0}秒后开始...", "The game will start in {#0} seconds...",
                "Game starts in {#0} second...", "The game is starting in {#0}s...", "Game starts in {#0} sec...");
        expect(game, "zh_cn", "矿区将在{#0}分钟后重置！", "The mine will reset in {#0} minutes！", "Mine resets in {#0}m！");
        expect(game, "zh_cn", "你的私人矿区将在{#0}分钟后重置!", "Your private mine will reset in {#0} minutes!");
        expect(game, "zh_cn", "你的{#0}将在{#1}分钟后重置!", "Your {#0} will reset in {#1} minutes!");
        expect(game, "zh_tw", "{#0}將在{#1}小時後重置", "The {#0} will be reset in {#1} hour");
        expect(game, "zh_cn", "剩余时间：{#0}秒", "Time remaining: {#0} sec", "Remaining Time：{#0}s");
        expect(game, "zh_cn", "游戏将在{#0}分{#1}秒后开始", "Game starts in {#0}m {#1}s");
        expect(game, "zh_cn", "你出售了{#0}件物品，获得{#1}.", "You have sold {#0} item for {#1}.",
                "You successfully sold {#0} item(s) for {#1}.");
        expect(game, "zh_tw", "你購買了{#0}件物品，花費{#1}枚金幣", "You purchased {#0} items for {#1} coin");
        expect(game, "zh_cn", "{#0}已达到转生{#1}级!", "{#0} has reached Prestige {#1}!",
                "{#0} reached prestige level {#1}!", "{#0} has just reached Prestige {#1}!");
        expect(game, "zh_cn", "你收到了{#0}把钻石镐", "You received {#0}x Diamond Pickaxe",
                "You have received {#0} × Diamond Pickaxes", "You received x{#0} Diamond Pickaxe",
                "You received Diamond Pickaxe x{#0}", "You obtained {#0} Diamond Pickaxe");
        expect(game, "zh_tw", "你收到了{#0}個金蘋果", "You received {#0}X Golden Apples");
        expect(game, "zh_cn", "你的余额为{#0}", "Your balance：{#0}", "Your balance is {#0}");
        expect(game, "en_us", "You mined {#0} blocks", "你挖掘了{#0}个方块", "你挖掘了{#0}個方塊");
        expect(game, "en_gb", "{#0} has reached Prestige {#1}!", "{#0}已达到转生{#1}级!");

        // Slot values (including player names and custom terms) must remain opaque and used exactly once.
        expect(game, "zh_cn", "§e{#0}§r已达到转生&b{#1}&r级!!", "§e{#0}§r has reached Prestige &b{#1}&r!!");
        expect(game, "zh_tw", "§a你挖掘了§e{#0}§7個方塊！§r", "§aYou mined §e{#0}§7 block！§r");
        expect(game, "zh_cn", "你收到了§e{#0}§b把钻石镐§r!", "You received §e{#0}x §bDiamond Pickaxe§r!");
        expect(game, "zh_cn", "{#0}已达到{#1}{#2}级!", "{#0} has reached {#1} {#2}!");
        expect(game, "zh_cn", "你收到了{#0}×§b{#1}§r", "You received {#0}x §b{#1}§r");
        expect(game, "zh_cn", "你收到了{#0}把{#1}镐", "You received {#0}x {#1} Pickaxe");
        expect(game, "zh_cn", "你获得了{#0}{#1}", "You have earned {#0} {#1}");
        expect(game, "zh_cn", null, "{#0} has not reached Prestige {#1}!", "You received {#0}x arbitrary words",
                "You have not earned {#0} coins", "You mined {#0} blocks in spawn", "You mined {#1} blocks",
                "You sold {#0} items for {#0}", "/pay {#0}", "minecraft:diamond_pickaxe {#0}", "You earned {amount} coins");
        expect(game, "fr_fr", null, "You earned {#0} coins");
        custom();
        protection();
        actions(new File(args[1], "dictionary"));
        System.out.println("PASS configured game templates / inflections / colours / protected slots");
    }

    private static void actions(File dictionary) throws Exception {
        DictionaryTranslator local = new DictionaryTranslator(new File(dictionary, "terms.yml"), new File(dictionary, "zh_tw.yml"));
        for (String[] row : new String[][]{
                {"Mine", "矿区"}, {"Prestige", "威望"}, {"Sell All", "全部出售"},
                {"Click to Mine", "点击挖矿"}, {"Click to Prestige!", "点击转生!"},
                {"Click to Sell All", "点击全部出售"}, {"Sell All Items", "出售全部物品"},
                {"Mine 1,500 blocks", "挖掘1,500个方块"}, {"Mine %amount% blocks", "挖掘%amount%个方块"},
                {"§bMine §e{count}§7 blocks!", "§b挖掘§e{count}§7个方块!"},
                {"Mine ${amount} blocks", "挖掘${amount}个方块"},
                {"Mine %1$s blocks", "挖掘%1$s个方块"},
                {"Click /party invite Mine", "点击 /party invite Mine"},
                {"Team: Sell All", "队伍: Sell All"}, {"Guild: Prestige", "公会: Prestige"}
        }) {
            String actual = local.translate(row[0], "en_us", "zh_cn");
            if (!row[1].equals(actual)) throw new AssertionError(row[0] + " -> " + actual);
        }
        String tw = local.translate("Mine 150 blocks", "en_us", "zh_tw");
        if (!"挖掘150個方塊".equals(tw)) throw new AssertionError(tw);
    }

    // Exercise the same name guard through the public local dictionary, without constructing a service.
    private static void protection() {
        YamlConfiguration terms = new YamlConfiguration();
        terms.set("blocks mined._custom", true);
        terms.set("blocks mined.zh_cn", "已挖掘方块数");
        terms.set("payment received._custom", true);
        terms.set("payment received.zh_cn", "已收款");
        terms.set("diamond._custom", true);
        terms.set("diamond.zh_cn", "宝石");
        terms.set("sell all._custom", true);
        terms.set("sell all.en", "Sell All");
        terms.set("sell all.zh_cn", "一键出售");
        terms.set("rank._custom", true);
        terms.set("rank.zh_cn", "矿阶");
        terms.set("rank.en", "Rank");
        DictionaryTranslator local = new DictionaryTranslator(terms, null);
        if (!"Rank Sell All".equals(local.translate("矿阶一键出售", "zh_cn", "en_us"))) {
            throw new AssertionError("adjacent reverse aliases");
        }
        for (String[] row : new String[][] {
                {"Blocks Mined", "已挖掘方块数"}, {"Payment Received", "已收款"}, {"Diamond", "宝石"},
                {"§eDia§6mond§r has reached Prestige 5!", "§eDia§6mond§r has reached Prestige 5!"},
                {"minecraft:diamond", "minecraft:diamond"}, {"%diamond%", "%diamond%"}
        }) {
            String result = local.translate(row[0], "en_us", "zh_cn");
            if (!row[1].equals(result)) throw new AssertionError(row[0] + " -> " + result);
        }
    }

    private static void custom() {
        GameTemplates rules = new GameTemplates(Arrays.asList(
                row("You mined {9} blocks", "旧版{9}"), row("You mined {amount} block", "单数{amount}"),
                row("Give {player_id} {0} coins", "将{0}枚金币交给{player_id}"),
                row("[Game.+] {value}", "原样{value}"), row("Bad {0} {0}", "重复{0}"),
                row("Missing {one}", "缺失{two}"), row("Duplicate {one}", "重复{one}{one}"),
                row("Invalid {10}", "无效"), row("Invalid braces", "{not valid}"), row("Wrong", "错误{a}"),
                row("Internal {#0} {one}", "内部{one}")));
        expect(rules, "zh_cn", "旧版{#0}", "You mined {#0} blocks");
        expect(rules, "zh_cn", "单数{#0}", "You mined {#0} block");
        expect(rules, "zh_cn", "将&b{#1}&r枚金币交给§6{#0}§7", "Give §6{#0}§7 &b{#1}&r coins");
        expect(rules, "en_us", "Give {#1} {#0} coins", "将{#0}枚金币交给{#1}");
        expect(rules, "zh_cn", "原样{#0}", "[Game.+] {#0}");
        expect(rules, "zh_cn", null, "GameX {#0}", "Bad {#0} {#1}", "Missing {#0}", "Duplicate {#0}",
                "Internal {#0} {#1}", "Invalid {10}", "Invalid braces", "Wrong", "You earned {#0} coins");
        expect(new GameTemplates(Collections.emptyList()), "zh_cn", null, "You earned {#0} coins");
    }

    private static Map<?,?> row(String en, String zh) {
        Map<String,String> row = new HashMap<>();
        row.put("en", en);
        row.put("zh_cn", zh);
        return row;
    }

    private static void expect(GameTemplates game, String target, String expected, String... inputs) {
        for (String input : inputs) {
            String actual = game.render(input, target);
            if (!Objects.equals(expected, actual)) throw new AssertionError(input + " -> " + target
                    + ": expected [" + expected + "], got [" + actual + "]");
        }
    }
}
