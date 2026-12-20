package cn.comicalpixel.cpi18n.command;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.lang.LocaleDefinition;
import cn.comicalpixel.cpi18n.storage.Storage;
import net.bai.cpi18n.FeatureManager;
import net.bai.cpi18n.command.CommandMessages;
import net.bai.cpi18n.command.FeatureCommandRouter;
import net.bai.cpi18n.listener.ClientLanguageListener;
import net.bai.cpi18n.nms.NmsAccess;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** /lang 与 /cpi18n 命令处理器。 */
public final class LangCommand implements CommandExecutor, TabCompleter {

    private final CommandMessages messages;
    private final Cpi18n plugin;
    private final boolean managementCommand;
    private final FeatureCommandRouter featureRouter;

    public LangCommand(Cpi18n plugin, boolean managementCommand) {
        this.plugin = plugin;
        this.messages = new CommandMessages(plugin);
        this.managementCommand = managementCommand;
        this.featureRouter = managementCommand && plugin.getFeatureManager() != null
                ? new FeatureCommandRouter(plugin) : null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!managementCommand) {
            return handleLanguageCommand(sender, args);
        }
        if (featureRouter != null && featureRouter.handle(sender, args)) {
            return true;
        }
        if (args.length == 0 || "help".equalsIgnoreCase(args[0])) {
            int page = 1;
            if (args.length > 2) {
                messages.send(sender, "help.usage");
                return true;
            }
            if (args.length == 2) {
                try {
                    page = Integer.parseInt(args[1]);
                } catch (NumberFormatException ignored) {
                    messages.send(sender, "help.invalid-number");
                    return true;
                }
            }
            sendHelp(sender, page);
            return true;
        }
        String subcommand = args[0].toLowerCase(Locale.ROOT);
        if ("reload".equals(subcommand)) {
            return reload(sender, args);
        }
        if ("info".equals(subcommand)) {
            return info(sender, args);
        }
        if ("set".equals(subcommand)) {
            return set(sender, args);
        }
        if ("version".equals(subcommand)) {
            if (args.length == 1) sendVersion(sender);
            else messages.send(sender, "help.entries.version");
            return true;
        }
        messages.send(sender, "unknown");
        return true;
    }

    private boolean handleLanguageCommand(CommandSender sender, String[] args) {
        if (args.length > 0 && "reload".equalsIgnoreCase(args[0])) {
            return reload(sender, args);
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.stripColor(messages.text(sender, "player-only")));
            return true;
        }
        if (!sender.hasPermission("cpi18n.use")) {
            messages.send(sender, "no-permission");
            return true;
        }
        Player player = (Player) sender;
        if (plugin.getFeatureManager() != null && plugin.getFeatureManager().isLanguageLocked(player.getUniqueId())) {
            messages.send(sender, "locked", "locale", plugin.getFeatureManager().getLockedLanguage(player.getUniqueId()));
            return true;
        }
        if (args.length == 0) {
            if (plugin.getPaginationGui() != null) {
                plugin.getPaginationGui().open(player);
            } else {
                plugin.getLanguageGui().open(player);
            }
            return true;
        }
        if (args.length != 1) {
            messages.send(player, "reset".equalsIgnoreCase(args[0]) ? "help.entries.reset" : "help.entries.select");
            return true;
        }
        if ("reset".equalsIgnoreCase(args[0])) {
            reset(player);
            return true;
        }
        String code = LanguageManager.normalize(args[0]);
        if (code == null || !plugin.getLanguageManager().hasLocale(code)) {
            messages.send(player, "invalid", "input", args[0]);
            messages.send(player, "available", "locales", plugin.getLanguageManager().describeLocales());
            return true;
        }
        plugin.getLanguageManager().setPlayerLocale(player.getUniqueId(), code);
        LocaleDefinition definition = plugin.getLanguageManager().getLocale(code);
        messages.send(player, "set", "name", definition == null ? code : definition.getDisplayName());
        return true;
    }

    private void reset(Player player) {
        UUID id = player.getUniqueId();
        LanguageManager languages = plugin.getLanguageManager();
        languages.resetPlayerLocale(id, success -> {
            if (!plugin.isEnabled() || !player.isOnline() || plugin.getServer().getPlayer(id) != player) return;
            FeatureManager features = plugin.getFeatureManager();
            String locked = features == null ? null : features.getLockedLanguage(id);
            if (locked != null) {
                messages.send(player, "locked", "locale", locked);
                return;
            }
            if (!success) {
                messages.send(player, "reset-failed");
                return;
            }
            String client = NmsAccess.clientLanguage(player);
            languages.applyClientLocale(id, languages.hasLocale(client) ? client : FeatureManager.mapClientLanguage(client));
            if (plugin.getPacketTranslator() != null) plugin.getPacketTranslator().refreshPlayer(player);
            messages.send(player, "reset");
            // A manual preference may have suppressed the original join probes on older servers.
            if (client == null) new ClientLanguageListener(plugin).probeAfterJoin(player);
        });
    }

    private boolean reload(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cpi18n.reload")) {
            messages.send(sender, "permission-required", "permission", "cpi18n.reload");
            return true;
        }
        if (args.length != 1) {
            messages.send(sender, "help.entries.reload");
            return true;
        }
        // Both command executors share the plugin's reload guard; a busy reload replies false.
        plugin.reloadAsync(success -> {
            if (!plugin.isEnabled() || sender instanceof Player
                    && plugin.getServer().getPlayer(((Player) sender).getUniqueId()) != sender) return;
            String key = success ? "reloaded" : "reload-failed";
            if (success && plugin.getTranslationService().hasCacheWarning()) key = "reload-cache-warning";
            messages.send(sender, key);
        });
        return true;
    }

    private boolean info(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cpi18n.info")) {
            messages.send(sender, "permission-required", "permission", "cpi18n.info");
            return true;
        }
        if (args.length == 1) {
            LanguageManager languages = plugin.getLanguageManager();
            messages.send(sender, "info.server", "default", languages.getDefaultLocale(), "source", languages.getSourceLocale(),
                    "locales", languages.describeLocales(), "storage", plugin.getStorage().getClass().getSimpleName());
            return true;
        }
        if (args.length > 2) {
            messages.send(sender, "info.usage");
            return true;
        }
        OfflinePlayer target = findPlayer(args[1]);
        if (target == null) {
            messages.send(sender, "player-not-found", "input", args[1]);
            return true;
        }
        UUID id = target.getUniqueId();
        String name = target.getName();
        LanguageManager languages = plugin.getLanguageManager();
        if (target.isOnline()) {
            sendPlayerHeader(sender, name, id);
            messages.send(sender, "info.effective", "locale", languages.getPlayerLocale(id));
            return true;
        }
        Storage source = plugin.getStorage();
        languages.readSavedLocale(id).whenComplete((saved, error) -> {
            Runnable reply = () -> {
                if (!plugin.isEnabled() || !sender.hasPermission("cpi18n.info")
                        || sender instanceof Player && Bukkit.getPlayer(((Player) sender).getUniqueId()) != sender) return;
                sendPlayerHeader(sender, name, id);
                if (source != plugin.getStorage() || error != null) {
                    if (error != null) plugin.getLogger().warning("查询离线玩家语言失败 (" + id + "): "
                            + (error.getCause() == null ? error : error.getCause()).getClass().getSimpleName());
                    messages.send(sender, error != null ? "info.read-failed" : "info.storage-changed");
                    return;
                }
                String locked = plugin.getFeatureManager().getLockedLanguage(id);
                messages.send(sender, "info.saved", "locale", saved == null ? messages.text(sender, "info.no-record") : saved);
                if (locked != null) messages.send(sender, "info.lock", "locale", locked);
            };
            if (Bukkit.isPrimaryThread()) reply.run();
            else if (plugin.isEnabled()) {
                try { Bukkit.getScheduler().runTask(plugin, reply); }
                catch (org.bukkit.plugin.IllegalPluginAccessException stopping) { /* disabled during query */ }
            }
        });
        return true;
    }

    private void sendPlayerHeader(CommandSender sender, String name, UUID id) {
        messages.send(sender, "info.player", "player", name == null ? messages.text(sender, "info.unknown-name") : name,
                "uuid", id.toString());
    }

    private boolean set(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cpi18n.set")) {
            messages.send(sender, "permission-required", "permission", "cpi18n.set");
            return true;
        }
        if (args.length != 3) {
            messages.send(sender, "admin-set.usage");
            return true;
        }
        OfflinePlayer target = findPlayer(args[1]);
        String locale = LanguageManager.normalize(args[2]);
        if (target == null) {
            messages.send(sender, "player-not-found", "input", args[1]);
            return true;
        }
        if (locale == null || !plugin.getLanguageManager().hasLocale(locale)) {
            messages.send(sender, "invalid", "input", args[2]);
            messages.send(sender, "available", "locales", plugin.getLanguageManager().describeLocales());
            return true;
        }
        String locked = plugin.getFeatureManager().getLockedLanguage(target.getUniqueId());
        if (locked != null && !locked.equals(locale)) {
            messages.send(sender, "admin-set.locked", "locale", locked);
            return true;
        }
        plugin.getLanguageManager().setPlayerLocale(target.getUniqueId(), locale);
        String name = target.getName();
        String label = name == null || name.trim().isEmpty() ? target.getUniqueId().toString() : name;
        messages.send(sender, "admin-set.success", "player", label, "locale", locale);
        Player online = target.getPlayer();
        if (online != null) {
            messages.send(online, "admin-set.notice", "locale", locale);
        }
        return true;
    }

    private static final int HELP_PAGE_SIZE = 7;

    private List<HelpEntry> helpEntries(CommandSender sender) {
        List<HelpEntry> entries = new ArrayList<>();
        if (sender instanceof Player && sender.hasPermission("cpi18n.use")) {
            entries.add(new HelpEntry("open", "/lang"));
            entries.add(new HelpEntry("select", "/lang "));
            entries.add(new HelpEntry("reset", "/lang reset"));
        }
        entries.add(new HelpEntry("help", "/cpi18n help "));
        entries.add(new HelpEntry("version", "/cpi18n version"));
        if (sender instanceof Player && sender.hasPermission("cpi18n.admin")) {
            entries.add(new HelpEntry("admin", "/cpi18n admin"));
        }
        if (sender.hasPermission("cpi18n.reload")) entries.add(new HelpEntry("reload", "/cpi18n reload"));
        if (sender.hasPermission("cpi18n.info")) entries.add(new HelpEntry("info", "/cpi18n info "));
        if (sender.hasPermission("cpi18n.set")) entries.add(new HelpEntry("set", "/cpi18n set "));
        if (sender.hasPermission("cpi18n.languages")) entries.add(new HelpEntry("languages", "/cpi18n languages"));
        if (sender.hasPermission("cpi18n.dependency")) entries.add(new HelpEntry("dependency", "/cpi18n dependency"));
        if (sender.hasPermission("cpi18n.doctor")) entries.add(new HelpEntry("doctor", "/cpi18n doctor"));
        if (sender.hasPermission("cpi18n.benchmark")) entries.add(new HelpEntry("benchmark", "/cpi18n benchmark "));
        if (sender.hasPermission("cpi18n.validate")) entries.add(new HelpEntry("validate", "/cpi18n validate"));
        if (sender.hasPermission("cpi18n.debug")) entries.add(new HelpEntry("debug", "/cpi18n debug"));
        if (sender.hasPermission("cpi18n.test")) entries.add(new HelpEntry("test", "/cpi18n test "));
        if (sender.hasPermission("cpi18n.trace")) entries.add(new HelpEntry("trace", "/cpi18n trace "));
        if (sender.hasPermission("cpi18n.stats")) entries.add(new HelpEntry("stats", "/cpi18n stats"));
        if (sender.hasPermission("cpi18n.missing")) {
            entries.add(new HelpEntry("missing", "/cpi18n missing list "));
            entries.add(new HelpEntry("missing-top", "/cpi18n missing top"));
            if (sender.hasPermission("cpi18n.missing.edit")) {
                entries.add(new HelpEntry("missing-ignore", "/cpi18n missing ignore "));
                if (sender.hasPermission("cpi18n.terms") && sender.hasPermission("cpi18n.terms.edit")) {
                    entries.add(new HelpEntry("missing-add", "/cpi18n missing add "));
                }
                entries.add(new HelpEntry("missing-clear", "/cpi18n missing clear"));
            }
        }
        if (sender.hasPermission("cpi18n.cache")) {
            entries.add(new HelpEntry("cache", "/cpi18n cache"));
            if (sender.hasPermission("cpi18n.cache.clear")) {
                entries.add(new HelpEntry("cache-clear", "/cpi18n cache clear"));
                entries.add(new HelpEntry("cache-remove", "/cpi18n cache remove "));
            }
        }
        if (sender.hasPermission("cpi18n.lock")) {
            entries.add(new HelpEntry("lock", "/cpi18n lock "));
            if (sender.hasPermission("cpi18n.lock.edit")) entries.add(new HelpEntry("lock-edit", "/cpi18n lock "));
        }
        if (sender.hasPermission("cpi18n.terms")) {
            entries.add(new HelpEntry("terms", "/cpi18n terms "));
            if (sender.hasPermission("cpi18n.terms.export")) {
                entries.add(new HelpEntry("terms-export", "/cpi18n terms export"));
            }
            if (sender.hasPermission("cpi18n.terms.edit")) {
                entries.add(new HelpEntry("terms-add", "/cpi18n terms add "));
                entries.add(new HelpEntry("terms-remove", "/cpi18n terms remove "));
                entries.add(new HelpEntry("terms-reload", "/cpi18n terms reload"));
            }
        }
        if (sender.hasPermission("cpi18n.protect")) {
            entries.add(new HelpEntry("protect", "/cpi18n protect list"));
            if (sender.hasPermission("cpi18n.protect.edit")) entries.add(new HelpEntry("protect-edit", "/cpi18n protect "));
        }
        return entries;
    }

    private static final class HelpEntry {
        final String key, suggestion;

        HelpEntry(String key, String suggestion) {
            this.key = "help.entries." + key;
            this.suggestion = suggestion;
        }
    }

    private static int helpPages(List<HelpEntry> entries) {
        return (entries.size() + HELP_PAGE_SIZE - 1) / HELP_PAGE_SIZE;
    }

    private void sendHelp(CommandSender sender, int page) {
        List<HelpEntry> entries = helpEntries(sender);
        int pages = helpPages(entries);
        if (page < 1 || page > pages) {
            messages.send(sender, "help.out-of-range", "range", pages == 1 ? "1" : "1–" + pages);
            return;
        }
        messages.send(sender, "help.title", "version", plugin.getDescription().getVersion(),
                "page", Integer.toString(page), "pages", Integer.toString(pages));
        messages.send(sender, "help.divider");
        int first = (page - 1) * HELP_PAGE_SIZE;
        for (HelpEntry entry : entries.subList(first, Math.min(first + HELP_PAGE_SIZE, entries.size()))) {
            messages.helpLink(sender, entry.key, entry.suggestion, false);
        }
        if (page > 1) sendPageLink(sender, "help.previous", page - 1);
        if (page < pages) sendPageLink(sender, "help.next", page + 1);
        messages.send(sender, "help.divider");
        messages.send(sender, "help.credits");
    }

    private void sendPageLink(CommandSender sender, String key, int page) {
        messages.helpLink(sender, key, "/cpi18n help " + page, true, "page", Integer.toString(page));
    }

    private void sendVersion(CommandSender sender) {
        messages.send(sender, "version", "version", plugin.getDescription().getVersion(),
                "authors", String.join(", ", plugin.getDescription().getAuthors()),
                "server", Bukkit.getName() + " " + Bukkit.getVersion(),
                "online", Integer.toString(Bukkit.getOnlinePlayers().size()));
    }

    private OfflinePlayer findPlayer(String input) {
        Player online = Bukkit.getPlayerExact(input);
        if (online != null) return online;
        try {
            return Bukkit.getOfflinePlayer(UUID.fromString(input));
        } catch (IllegalArgumentException ignored) {
            @SuppressWarnings("deprecation")
            OfflinePlayer byName = Bukkit.getOfflinePlayer(input);
            return byName.hasPlayedBefore() ? byName : null;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!managementCommand) {
            if (args.length != 1) return Collections.emptyList();
            List<String> suggestions = new ArrayList<String>();
            if (sender.hasPermission("cpi18n.reload")) suggestions.add("reload");
            if (!(sender instanceof Player) || !sender.hasPermission("cpi18n.use")) return filter(suggestions, args[0]);
            if (plugin.getFeatureManager() != null
                    && plugin.getFeatureManager().isLanguageLocked(((Player) sender).getUniqueId())) {
                return filter(suggestions, args[0]);
            }
            suggestions.add("reset");
            for (LocaleDefinition definition : plugin.getLanguageManager().getLocales()) {
                if (!"reset".equals(definition.getCode())) suggestions.add(definition.getCode());
            }
            return filter(suggestions, args[0]);
        }
        if (args.length == 1) {
            List<String> suggestions = new ArrayList<>(Arrays.asList("help", "version"));
            if (sender instanceof Player && sender.hasPermission("cpi18n.admin")) suggestions.add("admin");
            for (String sub : Arrays.asList("info", "set", "reload", "languages", "dependency", "cache", "validate", "lock", "terms", "protect",
                    "debug", "test", "trace", "stats", "doctor", "benchmark", "missing")) {
                if (sender.hasPermission("cpi18n." + sub)) suggestions.add(sub);
            }
            return filter(suggestions, args[0]);
        }
        if (args.length == 2 && "help".equalsIgnoreCase(args[0])) {
            int pages = helpPages(helpEntries(sender));
            List<String> numbers = new ArrayList<>();
            for (int page = 1; page <= pages; page++) numbers.add(Integer.toString(page));
            return filter(numbers, args[1]);
        }
        if (args.length < 2) return Collections.emptyList();
        String sub = args[0].toLowerCase(Locale.ROOT);
        if ("terms".equals(sub) && featureRouter != null) {
            return filter(featureRouter.completeTerms(sender, args), args[args.length - 1]);
        }
        if ("missing".equals(sub) && featureRouter != null) {
            return filter(featureRouter.completeMissing(sender, args), args[args.length - 1]);
        }
        if (!sender.hasPermission("cpi18n." + sub)) return Collections.emptyList();
        if (args.length == 2 && ("info".equals(sub) || "set".equals(sub) || "lock".equals(sub))) {
            List<String> names = new ArrayList<>();
            for (Player player : Bukkit.getOnlinePlayers()) names.add(player.getName());
            return filter(names, args[1]);
        }
        if ("cache".equals(sub) && sender.hasPermission("cpi18n.cache.clear")) {
            if (args.length == 2) return filter(Arrays.asList("clear", "remove"), args[1]);
            if (args.length == 3 && "remove".equalsIgnoreCase(args[1])) return locales(args[2], false);
        }
        if (args.length == 2 && "protect".equals(sub)) {
            return filter(sender.hasPermission("cpi18n.protect.edit")
                    ? Arrays.asList("list", "add", "remove") : Collections.singletonList("list"), args[1]);
        }
        if ("test".equals(sub) || "trace".equals(sub)) {
            if (args.length == 2 && args[1].startsWith("-")) return filter(FeatureCommandRouter.previewOptions(), args[1]);
            if (args.length == 2) return locales(args[1], false);
            if (args.length == 3 && args[1].startsWith("--")) return locales(args[2], false);
            if (args.length == 3) return filter(FeatureCommandRouter.previewOptions(), args[2]);
        }
        if (args.length == 3 && "set".equals(sub)) return locales(args[2], false);
        if (args.length == 3 && "lock".equals(sub) && sender.hasPermission("cpi18n.lock.edit")) {
            return locales(args[2], true);
        }
        return Collections.emptyList();
    }

    private List<String> locales(String prefix, boolean includeClear) {
        List<String> locales = new ArrayList<>();
        for (LocaleDefinition definition : plugin.getLanguageManager().getLocales()) locales.add(definition.getCode());
        if (includeClear) locales.add("clear");
        return filter(locales, LanguageManager.normalize(prefix));
    }

    private List<String> filter(List<String> values, String prefix) {
        List<String> result = new ArrayList<String>();
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        for (String value : values) if (value.toLowerCase(Locale.ROOT).startsWith(lower)) result.add(value);
        return result;
    }
}
