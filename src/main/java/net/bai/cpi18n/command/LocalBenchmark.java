package net.bai.cpi18n.command;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/** Only fixed, short samples. Only the command and the scheduled reply access the sender. */
final class LocalBenchmark {
    private static final String PERMISSION = "cpi18n.benchmark";
    private static final int DEFAULT = 64, MAX = 256;
    private static final long BUDGET = TimeUnit.MILLISECONDS.toNanos(250);
    private static final String[][] SAMPLES = {
            {"window", "Shop", "商店"},
            {"item-name", "Diamond Sword", "钻石剑"},
            {"scoreboard", "Time left: 30 seconds", "剩余时间：30秒"},
            {"chat", "You earned 12 coins", "你获得了12枚金币"},
            {"title", "Game starts in 5 seconds", "游戏将在5秒后开始"},
            {"item-lore", "Click here to claim your daily reward", "点击这里领取每日奖励"}
    };

    private final Cpi18n plugin;
    private final CommandMessages messages;
    private final AtomicBoolean running = new AtomicBoolean();

    LocalBenchmark(Cpi18n plugin, CommandMessages messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    static int iterations(String[] args) {
        if (args.length == 1) return DEFAULT;
        if (args.length != 2 || !args[1].matches("[1-9][0-9]{0,2}")) return 0;
        int count = Integer.parseInt(args[1]);
        return count <= MAX ? count : 0;
    }

    boolean handle(CommandSender sender, String[] args) {
        if (!messages.require(sender, PERMISSION)) return true;
        int limit = iterations(args);
        TranslationService service = plugin.getTranslationService();
        if (limit == 0) {
            messages.send(sender, "help.entries.benchmark");
        } else if (service == null || !plugin.getConfig().getBoolean("translation.enabled", true)) {
            messages.send(sender, "service-unavailable");
        } else if (!running.compareAndSet(false, true)) {
            messages.send(sender, "benchmark.busy");
        } else {
            try {
                String locale = plugin.getLanguageManager().getDefaultLocale();
                BukkitScheduler scheduler = plugin.getServer().getScheduler();
                scheduler.runTaskAsynchronously(plugin, () -> {
                    try {
                        Result result = measure(service::preview, locale, limit, System::nanoTime);
                        scheduler.runTask(plugin, () -> reply(sender, service, locale, limit, result));
                    } catch (org.bukkit.plugin.IllegalPluginAccessException stopping) {
                        // Shutdown rejected the reply. Never access the sender on the worker.
                    } finally {
                        running.set(false);
                    }
                });
            } catch (RuntimeException rejected) {
                running.set(false);
                messages.send(sender, "benchmark.failed");
            }
        }
        return true;
    }

    private void reply(CommandSender sender, TranslationService service, String locale, int limit, Result result) {
        if (!plugin.isEnabled() || sender instanceof Player
                && plugin.getServer().getPlayer(((Player) sender).getUniqueId()) != sender
                || !sender.hasPermission(PERMISSION)) return;
        if (result == null || plugin.getTranslationService() != service) {
            messages.send(sender, "benchmark.failed");
            return;
        }
        messages.sendLocal(sender, "benchmark.result", "locale", locale,
                "count", String.valueOf(result.count), "limit", String.valueOf(limit),
                "changed", String.valueOf(result.changed), "average", String.valueOf(result.averageUs),
                "p95", String.valueOf(result.p95Us));
        if (result.count < limit) messages.send(sender, "benchmark.limited");
    }

    interface Preview {
        Map<String, String> apply(String text, String locale, String context);
    }

    static final class Result {
        int count, changed;
        long averageUs, p95Us;
    }

    static Result measure(Preview preview, String locale, int limit, LongSupplier clock) {
        if (limit < 1 || limit > MAX) return null;
        Result result = new Result();
        long[] times = new long[limit];
        int column = locale.startsWith("en") ? 2 : 1;
        long started = clock.getAsLong(), total = 0;
        for (int i = 0; i < limit; i++) {
            String[] sample = SAMPLES[i % SAMPLES.length];
            long before = clock.getAsLong();
            if (before - started >= BUDGET || Thread.currentThread().isInterrupted()) break;
            Map<String, String> row;
            try {
                row = preview.apply(sample[column], locale, sample[0]);
            } catch (RuntimeException failure) {
                return null;
            }
            times[i] = clock.getAsLong() - before;
            if (row == null || row.get("result") == null || "disabled".equals(row.get("reason"))) return null;
            if (!sample[column].equals(row.get("result"))) result.changed++;
            result.count++;
            total += times[i];
        }
        if (result.count == 0) return null;
        Arrays.sort(times, 0, result.count);
        result.averageUs = TimeUnit.NANOSECONDS.toMicros(total / result.count);
        result.p95Us = TimeUnit.NANOSECONDS.toMicros(times[(95 * result.count - 1) / 100]);
        return result;
    }
}
