package net.bai.cpi18n.command;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.translate.RemoteTranslator;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.FeatureManager;
import net.bai.cpi18n.translate.CustomTerms;
import org.bukkit.command.CommandSender;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** list/find/edit operate on the overlay; diagnostics inspect all layers without publishing them. */
final class TermCommand {
    private static final int PAGE_SIZE = 7;
    static final String VIEW = "cpi18n.terms";
    static final String EDIT = "cpi18n.terms.edit";
    static final String EXPORT = "cpi18n.terms.export";

    private final Cpi18n plugin;
    private final FeatureManager features;
    private final CommandMessages messages;

    TermCommand(Cpi18n plugin, CommandMessages messages) {
        this.plugin = plugin;
        this.features = plugin.getFeatureManager();
        this.messages = messages;
    }

    boolean handle(CommandSender sender, String[] args) {
        if (!messages.require(sender, VIEW)) return true;
        if (args.length == 1) {
            TermDiagnostics report = new TermDiagnostics(features.inspectTermLayers(false), null);
            messages.send(sender, "terms.count", "count", String.valueOf(report.globalCount()));
            if (!report.issues.isEmpty()) messages.send(sender, "terms.audit.warning");
            messages.send(sender, "terms.audit.usage");
            if (sender.hasPermission(EXPORT)) messages.send(sender, "help.entries.terms-export");
            return true;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "check":
            case "search":
            case "conflicts":
            case "validate":
                diagnose(sender, args, action);
                break;
            case "list":
            case "find":
                browse(sender, args, "find".equals(action));
                break;
            case "add":
                if (messages.require(sender, EDIT)) add(sender, args);
                break;
            case "remove":
                if (messages.require(sender, EDIT)) remove(sender, args);
                break;
            case "export":
                if (!messages.require(sender, EXPORT)) break;
                if (args.length != 2) messages.send(sender, "help.entries.terms-export");
                else export(sender);
                break;
            case "reload":
                if (!messages.require(sender, EDIT)) break;
                if (args.length != 2) messages.send(sender, "help.entries.terms-reload");
                else messages.send(sender, plugin.reloadDictionary() ? "terms.reloaded" : "terms.reload-failed");
                break;
            default:
                messages.send(sender, "terms.browse-usage");
                messages.send(sender, "terms.audit.usage");
                if (sender.hasPermission(EXPORT)) messages.send(sender, "help.entries.terms-export");
                if (sender.hasPermission(EDIT)) messages.send(sender, "terms.edit-usage");
        }
        return true;
    }

    private void export(CommandSender sender) {
        try {
            TermExport result = TermExport.save(plugin.getDataFolder().toPath(), features.inspectTermLayers(false),
                    System.currentTimeMillis());
            if (result == null) messages.send(sender, "terms.empty");
            else messages.sendLocal(sender, "terms.exported", "file", "exports/" + result.file,
                    "count", String.valueOf(result.count));
        } catch (IOException | RuntimeException failure) {
            messages.send(sender, "terms.export-failed");
        }
    }

    static final class Request {
        final String text;
        final int page;

        Request(String text, int page) {
            this.text = text;
            this.page = page;
        }
    }

    static Request parseRequest(String[] args) {
        boolean check = "check".equalsIgnoreCase(args[1]), query = check || "search".equalsIgnoreCase(args[1]);
        int end = args.length;
        if (query ? end < 3 : end > 3) return null;
        int page = 1;
        String last = args[end - 1];
        // check Pit 2 looks up a phrase, not page two. Explicit --page=N also disambiguates searches.
        if (end > 2 && (!query || last.startsWith("--page=") || !check && end > 3 && last.matches("[+-]?[0-9]+"))) {
            page = Integer.parseInt(last.startsWith("--page=") ? last.substring(7) : last);
            end--;
        }
        if (!query) return new Request(null, page);
        if (end == 2) return null;
        return new Request(String.join(" ", Arrays.asList(args).subList(2, end)), page);
    }

    private void diagnose(CommandSender sender, String[] args, String action) {
        Request request;
        try {
            request = parseRequest(args);
        } catch (NumberFormatException invalid) {
            messages.send(sender, "help.invalid-number");
            return;
        }
        if (request == null) {
            messages.send(sender, "terms.audit.usage");
            return;
        }
        String text = request.text;
        int page = request.page;
        boolean query = text != null;
        if (query && (text.length() > 4096 || text.matches("(?U)\\s*") || text.chars().anyMatch(Character::isISOControl))) {
            messages.send(sender, "invalid-text");
            return;
        }
        if (RemoteTranslator.isSensitive(text)) {
            messages.send(sender, "preview.redacted");
            return;
        }
        boolean validate = "validate".equals(action);
        TermDiagnostics report = new TermDiagnostics(features.inspectTermLayers(validate), plugin.getConfig());
        List<?> rows;
        switch (action) {
            case "check": rows = report.check(text); break;
            case "search": rows = report.matches(text, false); break;
            case "conflicts": rows = report.conflicts; break;
            default: rows = report.issues;
        }
        int pages = pages(rows.size());
        if (page < 1 || page > pages) {
            messages.send(sender, "help.out-of-range", "range", pages == 1 ? "1" : "1–" + pages);
            return;
        }
        messages.sendLocal(sender, "terms.audit." + action, "count", String.valueOf(rows.size()),
                "page", String.valueOf(page), "pages", String.valueOf(pages),
                "global", String.valueOf(report.globalCount()), "contexts", String.valueOf(report.contextCount()),
                "conflicts", String.valueOf(report.conflicts.size()));
        if (report.replaced) messages.send(sender, "terms.audit.replaced");
        if (!validate && !report.issues.isEmpty()) messages.send(sender, "terms.audit.warning");
        if (rows.isEmpty()) {
            messages.send(sender, query ? "terms.audit.no-match" : validate ? "terms.audit.valid" : "terms.audit.clear");
            return;
        }
        int start = (page - 1) * PAGE_SIZE;
        for (int i = start; i < Math.min(rows.size(), start + PAGE_SIZE); i++) {
            Object item = rows.get(i);
            if (item instanceof TermDiagnostics.Row) {
                messages.sendLocal(sender, "terms.audit.row", "number", String.valueOf(i + 1),
                        "entry", describe(sender, (TermDiagnostics.Row) item));
            } else if (item instanceof TermDiagnostics.Conflict) {
                TermDiagnostics.Conflict conflict = (TermDiagnostics.Conflict) item;
                messages.sendLocal(sender, conflict.reverse == null ? "terms.audit.override" : "terms.audit.reverse",
                        "number", String.valueOf(i + 1), "alias", safe(sender, conflict.reverse),
                        "old", describe(sender, conflict.previous), "winner", describe(sender, conflict.winner));
            } else {
                TermDiagnostics.Issue issue = (TermDiagnostics.Issue) item;
                messages.sendLocal(sender, "terms.audit.issue", "number", String.valueOf(i + 1),
                        "layer", layer(sender, issue.layer), "term", safe(sender, issue.key),
                        "reason", messages.text(sender, "terms.audit." + issue.type));
            }
        }
        String command = "/cpi18n terms " + action + (query ? " " + text + " --page=" : " ");
        if (page > 1) messages.helpLink(sender, "terms.previous", command + (page - 1), true, "page", String.valueOf(page - 1));
        if (page < pages) messages.helpLink(sender, "terms.next", command + (page + 1), true, "page", String.valueOf(page + 1));
    }

    private String describe(CommandSender sender, TermDiagnostics.Row row) {
        String target = row.value == null ? messages.text(sender, "terms.audit.protected") : safe(sender, row.value);
        if (row.mode != null) {
            return messages.text(sender, "terms.audit.context-row", "layer", safe(sender, row.layer),
                    "mode", row.mode, "priority", String.valueOf(row.priority),
                    "term", safe(sender, row.source), "value", target);
        }
        return messages.text(sender, "terms.audit.global-row", "layer", layer(sender, row.layer),
                "term", safe(sender, row.source), "value", target, "en", safe(sender, row.english),
                "tw", row.traditional == null ? messages.text(sender, "terms.audit.auto") : safe(sender, row.traditional));
    }

    private String layer(CommandSender sender, String name) {
        if (name.startsWith("module:") || name.contains("/")) return safe(sender, name);
        return messages.text(sender, "terms.audit.layer-" + name);
    }

    private String safe(CommandSender sender, String text) {
        if (text == null) return "";
        if (RemoteTranslator.isSensitive(text)) return messages.text(sender, "preview.redacted");
        String clean = text.replaceAll("[\\p{Cc}§]", " ");
        return clean.length() <= 80 ? clean : clean.substring(0, Character.isHighSurrogate(clean.charAt(79)) ? 79 : 80) + "…";
    }

    private void browse(CommandSender sender, String[] args, boolean find) {
        int index = find ? 3 : 2;
        if (args.length < index || args.length > index + 1
                || find && (!args[2].matches("(?U)\\S+") || args[2].chars().anyMatch(Character::isISOControl))) {
            messages.send(sender, "terms.browse-usage");
            return;
        }
        int page = 1;
        if (args.length > index) {
            try {
                page = Integer.parseInt(args[index]);
            } catch (NumberFormatException ignored) {
                messages.send(sender, "help.invalid-number");
                return;
            }
        }
        List<Map.Entry<String, String>> rows = matches(find ? args[2] : "");
        int pages = pages(rows.size());
        if (page < 1 || page > pages) {
            messages.send(sender, "help.out-of-range", "range", pages == 1 ? "1" : "1–" + pages);
            return;
        }
        if (rows.isEmpty()) {
            messages.send(sender, find ? "terms.no-match" : "terms.empty");
            return;
        }
        rows.sort(Map.Entry.comparingByKey(String.CASE_INSENSITIVE_ORDER));
        messages.send(sender, find ? "terms.matches" : "terms.title", "count", String.valueOf(rows.size()),
                "page", String.valueOf(page), "pages", String.valueOf(pages));
        int start = (page - 1) * PAGE_SIZE;
        for (int i = start; i < Math.min(rows.size(), start + PAGE_SIZE); i++) {
            Map.Entry<String, String> row = rows.get(i);
            messages.sendLocal(sender, "terms.row", "number", String.valueOf(i + 1),
                    "term", safe(sender, row.getKey()), "value", safe(sender, row.getValue()));
        }
        String command = "/cpi18n terms " + (find ? "find " + args[2] : "list");
        if (page > 1) pageLink(sender, command, "terms.previous", page - 1);
        if (page < pages) pageLink(sender, command, "terms.next", page + 1);
    }

    private void pageLink(CommandSender sender, String command, String key, int page) {
        messages.helpLink(sender, key, command + " " + page, true, "page", String.valueOf(page));
    }

    private List<Map.Entry<String, String>> matches(String keyword) {
        String needle = CustomTerms.normalize(keyword);
        List<Map.Entry<String, String>> rows = new ArrayList<>();
        for (Map.Entry<String, String> row : features.readCustomTerms().entrySet()) {
            if (needle.isEmpty() || CustomTerms.normalize(row.getKey()).contains(needle)
                    || CustomTerms.normalize(row.getValue()).contains(needle)) rows.add(row);
        }
        return rows;
    }

    private static int pages(int size) {
        return Math.max(1, (size + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    private void remove(CommandSender sender, String[] args) {
        String source = String.join(" ", Arrays.asList(args).subList(2, args.length));
        if (source.matches("(?U)\\s*") || source.chars().anyMatch(Character::isISOControl)) {
            messages.send(sender, "help.entries.terms-remove");
        } else if (!features.removeTerm(source.trim())) {
            messages.send(sender, "terms.remove-failed");
        } else {
            messages.send(sender, plugin.reloadDictionary() ? "terms.removed" : "terms.removed-pending");
        }
    }

    private void add(CommandSender sender, String[] args) {
        String[] pair = parseTermPair(args);
        if (pair == null) {
            messages.send(sender, "terms.usage");
            return;
        }
        save(sender, pair[0], pair[1]);
    }

    /** Both add commands publish the exact saved row. A failed write must leave the sample intact. */
    boolean save(CommandSender sender, String source, String target) {
        CustomTerms.Entry term = features.saveTerm(source, target);
        if (term == null) {
            messages.send(sender, "terms.save-failed");
            return false;
        }
        TranslationService service = plugin.getTranslationService();
        if (service == null || !service.applyTerm(term)) {
            messages.send(sender, plugin.getConfig().getBoolean("translation.enabled", true) ? "terms.saved" : "terms.inactive");
        } else {
            messages.sendLocal(sender, "terms.applied", "term", source, "value", target);
            plugin.refreshTranslatedViews();
        }
        return true;
    }

    private static String[] parseTermPair(String[] args) {
        int separator = -1;
        for (int i = 2; i < args.length; i++) {
            if (args[i].chars().anyMatch(Character::isISOControl)) return null;
            if (args[i].contains("=>")) {
                if (!"=>".equals(args[i]) || separator >= 0) return null;
                separator = i;
            }
        }
        if (separator < 0) {
            if (args.length != 4 || !args[2].matches("(?U)\\S+") || !args[3].matches("(?U)\\S+")) return null;
            return new String[] { args[2], args[3] };
        }
        List<String> tokens = Arrays.asList(args);
        String source = String.join(" ", tokens.subList(2, separator)).trim();
        String target = String.join(" ", tokens.subList(separator + 1, tokens.size())).trim();
        if (source.matches("(?U)\\s*") || target.matches("(?U)\\s*")) return null;
        return new String[] { source, target };
    }

    static List<String> actions(CommandSender sender) {
        if (!sender.hasPermission(VIEW)) return Collections.emptyList();
        List<String> actions = new ArrayList<>(Arrays.asList("list", "find", "check", "search", "conflicts", "validate"));
        if (sender.hasPermission(EXPORT)) actions.add("export");
        if (sender.hasPermission(EDIT)) actions.addAll(Arrays.asList("add", "remove", "reload"));
        return actions;
    }

    List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 2) return actions(sender);
        if (args.length < 3 || !sender.hasPermission(VIEW)) return Collections.emptyList();
        boolean edit = sender.hasPermission(EDIT);
        String action = args[1].toLowerCase(Locale.ROOT);
        // Never parse all dictionary files for every keystroke.
        if (args.length == 3 && ("conflicts".equals(action) || "validate".equals(action))) return Collections.singletonList("1");
        if (args.length > 3 && ("search".equals(action) || "check".equals(action))) return Collections.singletonList("--page=");
        boolean find = "find".equals(action);
        if ((args.length == 3 && "list".equals(action)) || (args.length == 4 && find)) {
            int count = find ? matches(args[2]).size() : features.readCustomTerms().size();
            List<String> result = new ArrayList<>();
            for (int i = 1; i <= pages(count); i++) result.add(String.valueOf(i));
            return result;
        }
        if (edit && "add".equals(action) && args.length >= 4 && !Arrays.asList(args).contains("=>")) {
            return Collections.singletonList("=>");
        }
        if (!(find && args.length == 3) && !(edit && "remove".equals(action))) return Collections.emptyList();
        // Bukkit replaces only the current token. Continue a multi-word source one word at a time.
        Set<String> result = new LinkedHashSet<>();
        String previous = String.join(" ", Arrays.asList(args).subList(2, args.length - 1));
        String prefix = previous.isEmpty() ? "" : previous + " ";
        for (String key : features.readCustomTerms().keySet()) {
            String name = key.trim().replaceAll("\\s+", " ");
            if (name.length() <= prefix.length() || !name.regionMatches(true, 0, prefix, 0, prefix.length())) continue;
            int end = name.indexOf(' ', prefix.length());
            result.add(name.substring(prefix.length(), end < 0 ? name.length() : end));
        }
        return new ArrayList<>(result);
    }
}
