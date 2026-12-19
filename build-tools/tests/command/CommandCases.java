package net.bai.cpi18n.command;

import net.bai.cpi18n.FeatureManager;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.plugin.Plugin;

import java.io.ByteArrayInputStream;
import java.io.Reader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** API-only cases. Arguments: an empty scratch directory and src/main/resources. No server or plugin instance. */
public final class CommandCases {
    public static void main(String[] args) throws Exception {
        requests();
        panel();
        layers(Paths.get(args[0]));
        languages(Paths.get(args[1]));
        System.out.println("PASS term requests, read-only layers, conflicts, validation, admin permissions/pages and messages");
    }

    private static void requests() {
        TermCommand.Request r = parse("terms check Pit 2");
        check(r.text.equals("Pit 2") && r.page == 1, "numbered phrase");
        r = parse("terms search Pit 2 --page=3");
        check(r.text.equals("Pit 2") && r.page == 3, "explicit page");
        r = parse("terms SEARCH Blue Sky 2");
        check(r.text.equals("Blue Sky") && r.page == 2, "multi-word search");
        check(parse("terms validate 4").page == 4 && parse("terms conflicts").page == 1, "report pages");
        check(parse("terms search") == null && parse("terms check --page=1") == null
                && parse("terms conflicts 2 3") == null, "invalid arity");
        try {
            parse("terms validate x");
            throw new AssertionError("invalid page accepted");
        } catch (NumberFormatException expected) { }
        check(FeatureCommandRouter.previewOptions().containsAll(Arrays.asList("--context=tab", "--context=bossbar")), "contexts");
    }

    private static TermCommand.Request parse(String words) { return TermCommand.parseRequest(words.split(" ")); }

    private static void panel() {
        Set<String> permissions = new HashSet<>();
        CommandSender sender = (CommandSender) Proxy.newProxyInstance(CommandCases.class.getClassLoader(),
                new Class<?>[]{CommandSender.class}, (proxy, method, args) -> {
                    if (method.getName().equals("hasPermission")) return permissions.contains(args[0]);
                    throw new AssertionError(method);
                });
        permissions.add("cpi18n.terms");
        check(AdminPanel.Action.visible(sender).isEmpty(), "missing panel permission");
        permissions.add("cpi18n.admin");
        List<AdminPanel.Action> allowed = AdminPanel.Action.visible(sender);
        check(allowed.size() == 3 && allowed.stream().allMatch(a -> a.permission.equals("cpi18n.terms")), "term reader");
        permissions.remove("cpi18n.terms");
        check(AdminPanel.Action.visible(sender).isEmpty(), "admin must not grant other permissions");
        for (AdminPanel.Action action : AdminPanel.Action.values()) {
            check(action.command.matches("stats|missing top|terms (list|conflicts|validate)|languages|dependency|cache|protect list|debug"),
                    "unexpected panel action: " + action.command);
            permissions.add(action.permission);
        }
        allowed = AdminPanel.Action.visible(sender);
        Set<AdminPanel.Action> seen = new HashSet<>();
        UUID viewer = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            AdminPanel.Page page = new AdminPanel.Page(viewer, i, allowed);
            check(page.index == i && page.pages == 2, "panel pagination");
            for (ClickType click : ClickType.values()) {
                check(page.accepts(viewer, click, InventoryAction.PICKUP_ALL) == (click == ClickType.LEFT), "click " + click);
            }
            check(!page.accepts(UUID.randomUUID(), ClickType.LEFT, InventoryAction.PICKUP_ALL), "another viewer");
            check(!page.accepts(viewer, ClickType.LEFT, InventoryAction.SWAP_WITH_CURSOR), "cursor swap");
            page.pending = true;
            check(!page.accepts(viewer, ClickType.LEFT, InventoryAction.PICKUP_ALL), "duplicate pending click");
            for (int slot = -1; slot < 64; slot++) {
                if (page.at(slot) != null) check(slot >= 10 && slot <= 16 && seen.add(page.at(slot)), "unsafe slot");
            }
        }
        check(seen.size() == allowed.size(), "lost action");
        permissions.clear();
        check(new AdminPanel.Page(viewer, 1, AdminPanel.Action.visible(sender)).index == 0, "permissions changed on next page");
    }

    private static void layers(Path dir) throws Exception {
        Path root = Files.createDirectory(dir.resolve("dictionary"));
        Path base = root.resolve("terms.yml"), delta = root.resolve("terms.custom.yml");
        String bundled = "shop: {en: Shop, zh_cn: 商店, previous-zh_cn: 旧商店}\non: 开启\n";
        String disk = "shop: 旧商店\n'blue  SKY': 蓝天\nBad: {en: Bad}\nList: []\nDup: 一\nDup: 二\n";
        String overlay = "entries:\n  'Blue sky': {en: Daytime sky, zh_cn: 晴天, zh_tw: 晴空}\n"
                + "  天坑二区: Pit 2\n  Rain: 晴空\n  A.B: 点号\n  Key: 旧值\n  KEY: 新值\n  'Count {0}': 数量\n";
        Files.write(base, disk.getBytes(StandardCharsets.UTF_8));
        Files.write(delta, overlay.getBytes(StandardCharsets.UTF_8));
        YamlConfiguration config = new YamlConfiguration();
        config.set("translation.dictionary.modules", Arrays.asList("pvp", "../bad"));
        config.set("translation.context-terms.tab.zh_cn.Shop.text", "商铺");
        config.set("translation.context-terms.tab.zh_cn.Shop.priority", 4);
        config.set("translation.context-terms.tab.zh_cn.SHOP", "低优先级");
        config.set("translation.context-terms.bossbar.zh_cn.Shop.translate", false);
        Plugin plugin = (Plugin) Proxy.newProxyInstance(CommandCases.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getDataFolder": return dir.toFile();
                        case "getConfig": return config;
                        case "getResource":
                            String path = (String) args[0];
                            check(path.equals("dictionary/terms.yml") || path.equals("dictionary/modules/pvp.yml"), "unknown resource");
                            return new ByteArrayInputStream((path.endsWith("pvp.yml") ? "Shop: 战斗商店\n" : bundled).getBytes(StandardCharsets.UTF_8));
                        default: throw new AssertionError(method);
                    }
                });
        FeatureManager fm = new FeatureManager(plugin);
        TermDiagnostics d = new TermDiagnostics(fm.inspectTermLayers(true), config);
        check(d.issues.stream().anyMatch(i -> i.key.equals("Dup") && i.type.equals("duplicate")), "collapsed YAML key");
        check(d.issues.stream().anyMatch(i -> i.key.equals("List") && i.type.equals("invalid")), "skipped YAML row");
        check(d.matches("ShOp", true).size() == 3 && d.contextCount() == 2, "global and two context rules");
        check(d.matches("战斗商店", true).get(0).layer.equals("module:pvp"), "stock copy shadowed a module");
        check(d.matches("商铺", true).get(0).priority == 4 && d.matches("低优先级", true).isEmpty(), "rule priority");
        check(d.matches("Shop", true).stream().anyMatch(row -> row.value == null), "protected rule");
        check(d.matches("blue    sky", true).get(0).value.equals("晴天") && d.matches("蓝天", true).isEmpty(), "override");
        check(d.check("蓝天").get(0) instanceof TermDiagnostics.Conflict, "check must explain a shadowed result");
        check(d.matches("daytime SKY", true).size() == 1 && d.matches("晴空", true).size() == 2, "explicit aliases");
        check(d.matches("Pit", true).isEmpty() && d.matches("pit", false).get(0).value.equals("天坑二区"), "reverse source");
        check(d.matches("a.b", true).size() == 1 && d.matches("on", true).size() == 1, "literal keys");
        check(d.conflicts.stream().anyMatch(c -> "晴空".equals(c.reverse) && c.winner.source.equals("Rain")), "alias conflict");
        for (String type : Arrays.asList("invalid", "duplicate", "slots", "unreadable")) {
            check(d.issues.stream().anyMatch(i -> type.equals(i.type)), "missing issue " + type);
        }
        check(!Files.exists(root.resolve("modules")) && Arrays.equals(Files.readAllBytes(base), disk.getBytes(StandardCharsets.UTF_8))
                && Arrays.equals(Files.readAllBytes(delta), overlay.getBytes(StandardCharsets.UTF_8)), "diagnostics wrote files");
        config.set("translation.dictionary.modules", null);
        Files.write(delta, "replace-base: true\nentries: {Shop: 新店}\n".getBytes(StandardCharsets.UTF_8));
        d = new TermDiagnostics(fm.inspectTermLayers(false), null);
        check(d.replaced && d.globalCount() == 1 && d.conflicts.isEmpty(), "replace-base retained lower layers");
        Files.write(delta, "entries: {a: 一, a: 二}\n".getBytes(StandardCharsets.UTF_8));
        d = new TermDiagnostics(fm.inspectTermLayers(true), null);
        check(d.issues.stream().anyMatch(i -> i.type.equals("unreadable") && i.layer.equals("custom")), "bad overlay hidden");
    }

    private static void languages(Path resources) throws Exception {
        Set<String> keys = null;
        for (String code : Arrays.asList("zh_cn", "zh_tw", "en_us")) {
            YamlConfiguration yaml = new YamlConfiguration();
            try (Reader reader = Files.newBufferedReader(resources.resolve("lang/" + code + ".yml"), StandardCharsets.UTF_8)) {
                yaml.load(reader);
            }
            ConfigurationSection messages = yaml.getConfigurationSection("messages.command");
            Set<String> current = new HashSet<>();
            for (String key : messages.getKeys(true)) {
                if (key.startsWith("terms.audit.") || key.startsWith("admin.")) current.add(key);
            }
            check(keys == null || keys.equals(current), "translation key mismatch: " + code);
            keys = current;
            for (AdminPanel.Action action : AdminPanel.Action.values()) {
                check(messages.isString("admin." + action.command.replace(' ', '-')), "missing panel label: " + action);
            }
            check(messages.isString("help.entries.admin") && messages.getString("help.entries.terms").contains("conflicts"), "help");
        }
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
