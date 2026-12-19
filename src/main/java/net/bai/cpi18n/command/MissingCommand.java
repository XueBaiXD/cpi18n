package net.bai.cpi18n.command;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.translate.RemoteTranslator;
import cn.comicalpixel.cpi18n.translate.TextComponents;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.translate.CustomTerms;
import net.bai.cpi18n.translate.UiSamples;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Browse only missing UI observations, never the separate prewarm candidates. */
final class MissingCommand {
    private static final String VIEW = "cpi18n.missing";
    private static final String EDIT = "cpi18n.missing.edit";
    private static final int PAGE_SIZE = 7, TOP_SIZE = 10, MAX_ID_SUGGESTIONS = 64;
    private static final List<String> UI_CONTEXTS = Arrays.asList("window", "inventory", "item-name", "item-lore", "scoreboard");
    private static final Pattern COLOR = Pattern.compile("(?i)[§&][0-9a-fk-orx]");
    private static final Pattern VARIABLE = Pattern.compile("[{}%<>\\[\\]]");
    private static final Pattern ENGLISH = Pattern.compile("[A-Za-z !?,:。()【】·+\\-'’]+\\.?");
    private final Cpi18n plugin;
    private final CommandMessages messages;
    private final TermCommand terms;

    MissingCommand(Cpi18n plugin, CommandMessages messages, TermCommand terms) {
        this.plugin = plugin;
        this.messages = messages;
        this.terms = terms;
    }

    boolean handle(CommandSender sender, String[] args) {
        if (!messages.require(sender, VIEW)) return true;
        String action = args.length == 1 ? "list" : args[1].toLowerCase(Locale.ROOT);
        boolean add = "add".equals(action), ignore = "ignore".equals(action);
        if ((add || ignore || "clear".equals(action)) && !messages.require(sender, EDIT)) return true;
        if (add && (!messages.require(sender, TermCommand.VIEW) || !messages.require(sender, TermCommand.EDIT))) return true;
        TranslationService service = plugin.getTranslationService();
        UiSamples samples = service == null ? null : service.samples();
        if (samples == null) {
            messages.send(sender, "service-unavailable");
            return true;
        }
        switch (action) {
            case "list":
            case "top":
                browse(sender, args, samples, "top".equals(action));
                break;
            case "ignore":
            case "add":
                if (add ? args.length < 4 : args.length != 3) messages.send(sender, "help.entries.missing-" + action);
                else edit(sender, args, service, add);
                break;
            case "clear":
                if (args.length != 2) messages.send(sender, "help.entries.missing-clear");
                else if (!plugin.getConfig().getBoolean("translation.missing.enabled", false)
                        && !plugin.getConfig().getBoolean("translation.auto-prewarm.enabled", false)) {
                    messages.send(sender, "missing.disabled");
                } else {
                    samples.clear();
                    messages.send(sender, "missing.cleared");
                }
                break;
            default:
                messages.send(sender, "help.entries.missing");
                messages.send(sender, "help.entries.missing-top");
                if (sender.hasPermission(EDIT)) {
                    messages.send(sender, "help.entries.missing-ignore");
                    if (canAdd(sender)) messages.send(sender, "help.entries.missing-add");
                    messages.send(sender, "help.entries.missing-clear");
                }
        }
        return true;
    }

    private void browse(CommandSender sender, String[] args, UiSamples samples, boolean top) {
        if (args.length > (top ? 2 : 3)) {
            messages.send(sender, top ? "help.entries.missing-top" : "help.entries.missing");
            return;
        }
        int page = 1;
        if (args.length == 3) {
            try {
                page = Integer.parseInt(args[2]);
            } catch (NumberFormatException invalid) {
                messages.send(sender, "help.invalid-number");
                return;
            }
        }
        List<UiSamples.Row> rows = samples.list();
        int pages = pages(rows.size());
        if (page < 1 || page > pages) {
            messages.send(sender, "help.out-of-range", "range", pages == 1 ? "1" : "1–" + pages);
            return;
        }
        if (rows.isEmpty()) {
            messages.send(sender, plugin.getConfig().getBoolean("translation.missing.enabled", false)
                    ? "missing.empty" : "missing.disabled");
            return;
        }
        int start = (page - 1) * PAGE_SIZE;
        int end = Math.min(rows.size(), top ? TOP_SIZE : start + PAGE_SIZE);
        messages.send(sender, top ? "missing.top" : "missing.title", "count", String.valueOf(top ? end : rows.size()),
                "page", String.valueOf(page), "pages", String.valueOf(pages));
        for (UiSamples.Row row : rows.subList(start, end)) {
            messages.sendLocal(sender, "missing.row", "id", String.valueOf(row.id), "count", String.valueOf(row.count),
                    "locale", row.locale, "context", row.context, "text", plain(row));
        }
        if (top) return;
        if (page > 1) pageLink(sender, "missing.previous", page - 1);
        if (page < pages) pageLink(sender, "missing.next", page + 1);
    }

    private void pageLink(CommandSender sender, String key, int page) {
        messages.helpLink(sender, key, "/cpi18n missing list " + page, true, "page", String.valueOf(page));
    }

    private static int pages(int count) {
        return Math.max(1, (count + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    private void edit(CommandSender sender, String[] args, TranslationService service, boolean add) {
        int id;
        try {
            id = Integer.parseInt(args[2]);
            if (id <= 0) throw new NumberFormatException();
        } catch (NumberFormatException invalid) {
            messages.send(sender, "missing.invalid-id");
            return;
        }
        UiSamples samples = service.samples();
        // A successful callback may have moved this ID off the missing board since the command was typed.
        if (!add) {
            messages.send(sender, samples.ignoreMissing(id) ? "missing.ignored" : "missing.not-found", "id", String.valueOf(id));
            return;
        }
        for (UiSamples.Row row : samples.list()) {
            if (row.id != id) continue;
            String target = String.join(" ", Arrays.asList(args).subList(3, args.length));
            add(sender, service, row, target);
            return;
        }
        messages.send(sender, "missing.not-found", "id", String.valueOf(id));
    }

    private static String plain(UiSamples.Row row) {
        return COLOR.matcher(row.text).replaceAll("").trim();
    }

    // The overlay has an English key and a zh_cn value, not an arbitrary source/target pair.
    private static boolean eligible(UiSamples.Row row, String source) {
        return UI_CONTEXTS.contains(row.context) && ("zh_cn".equals(row.locale) || "zh_tw".equals(row.locale))
                && ENGLISH.matcher(source).matches() && source.chars().anyMatch(Character::isLetter)
                && !RemoteTranslator.isSensitive(source);
    }

    private void add(CommandSender sender, TranslationService service, UiSamples.Row row, String target) {
        String source = plain(row);
        if (target.length() > 4096 || target.matches("(?U)\\s*") || target.chars().anyMatch(Character::isISOControl)) {
            messages.send(sender, "invalid-text");
        } else if (VARIABLE.matcher(source).find() || VARIABLE.matcher(target).find()) {
            messages.send(sender, "missing.template");
        } else if (!eligible(row, source)) {
            messages.send(sender, "missing.unsupported");
        } else if (!TextComponents.containsHan(target) || RemoteTranslator.isSensitive(target)
                || COLOR.matcher(target).find() || target.trim().startsWith("/")) {
            messages.send(sender, "missing.invalid-translation");
        } else {
            // A previously listed sample can outlive a manual edit or another sample for the same phrase.
            String key = CustomTerms.normalize(source);
            for (String existing : plugin.getFeatureManager().readCustomTerms().keySet()) {
                if (key.equals(CustomTerms.normalize(existing))) {
                    refreshTerm(service, key);
                    messages.send(sender, "missing.exists");
                    return;
                }
            }
            if (terms.save(sender, source, target.trim())) refreshTerm(service, key);
        }
    }

    // applyTerm schedules a full recheck on a worker. Probe only related labels on the command
    // thread: a successful disk write or a partial translation alone must not remove a miss.
    private static void refreshTerm(TranslationService service, String key) {
        service.samples().refresh(row -> row.text.length() >= key.length()
                && ("zh_cn".equals(row.locale) || "zh_tw".equals(row.locale))
                && CustomTerms.normalize(plain(row)).contains(key) && service.isSampleSolved(row));
    }

    private static boolean canAdd(CommandSender sender) {
        return sender.hasPermission(TermCommand.VIEW) && sender.hasPermission(TermCommand.EDIT);
    }

    List<String> complete(CommandSender sender, String[] args) {
        if (args.length < 2 || !sender.hasPermission(VIEW)) return Collections.emptyList();
        boolean edit = sender.hasPermission(EDIT);
        if (args.length == 2) {
            List<String> actions = new ArrayList<>(Arrays.asList("list", "top"));
            if (edit) {
                actions.add("ignore");
                if (canAdd(sender)) actions.add("add");
                actions.add("clear");
            }
            return actions;
        }
        if (args.length != 3) return Collections.emptyList();
        boolean list = "list".equalsIgnoreCase(args[1]);
        boolean add = edit && "add".equalsIgnoreCase(args[1]) && canAdd(sender);
        boolean ignore = edit && "ignore".equalsIgnoreCase(args[1]);
        if (!list && !add && !ignore) return Collections.emptyList();
        TranslationService service = plugin.getTranslationService();
        UiSamples samples = service == null ? null : service.samples();
        if (samples == null) return Collections.emptyList();
        List<UiSamples.Row> rows = samples.list();
        List<String> result = new ArrayList<>();
        if (list) {
            for (int i = 1; i <= pages(rows.size()); i++) result.add(String.valueOf(i));
        } else {
            // Filter before capping the packet so even a low-ranked ID is reachable by prefix.
            for (UiSamples.Row row : rows) {
                String id = String.valueOf(row.id);
                if (!id.startsWith(args[2]) || add && !eligible(row, plain(row))) continue;
                result.add(id);
                if (result.size() == MAX_ID_SUGGESTIONS) break;
            }
        }
        return result;
    }
}
