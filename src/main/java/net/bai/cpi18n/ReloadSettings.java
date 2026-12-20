package net.bai.cpi18n;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/** Parse into an isolated candidate. Bukkit's loadConfiguration logs invalid YAML and returns defaults. */
public final class ReloadSettings {
    private ReloadSettings() { }

    public static YamlConfiguration read(Plugin plugin) throws Exception {
        YamlConfiguration next = new YamlConfiguration();
        try (Reader reader = Files.newBufferedReader(new File(plugin.getDataFolder(), "config.yml").toPath(),
                StandardCharsets.UTF_8)) {
            next.load(reader);
        }
        if (next.getKeys(false).isEmpty()) throw new IOException("config.yml 为空");
        for (String section : Arrays.asList("storage", "storage.mysql", "packets", "translation",
                "packets.chat", "packets.items", "packets.scoreboard", "compat",
                "translation.remote", "translation.dictionary", "gui", "messages")) {
            if (next.contains(section) && !next.isConfigurationSection(section)) throw new IllegalArgumentException(section);
        }
        // A malformed privacy switch must not silently select the enabled default on startup.
        for (String path : Arrays.asList("packets.enabled", "packets.chat.enabled", "translation.enabled",
                "translation.remote.enabled", "translation.missing.enabled", "translation.auto-prewarm.enabled")) {
            if (next.contains(path) && !next.isBoolean(path)) throw new IllegalArgumentException(path);
        }
        for (String path : Arrays.asList("translation.remote.apply-to", "translation.protected-chat-prefixes",
                "translation.protected-words")) {
            if (!next.contains(path)) continue;
            if (!next.isList(path)) throw new IllegalArgumentException(path);
            for (Object entry : next.getList(path)) {
                if (!(entry instanceof String)) throw new IllegalArgumentException(path);
            }
        }
        try (InputStream stream = plugin.getResource("config.yml")) {
            if (stream == null) throw new IOException("缺少默认配置");
            YamlConfiguration defaults = new YamlConfiguration();
            defaults.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
            next.setDefaults(defaults);
        }
        if ("mysql".equalsIgnoreCase(next.getString("storage.type", "").trim())) {
            ConfigurationSection sql = next.getConfigurationSection("storage.mysql");
            if (sql == null || !sql.isInt("port") || sql.getInt("port") < 1 || sql.getInt("port") > 65535
                    || !sql.isBoolean("use-ssl") || !sql.isInt("connection-timeout-ms")
                    || sql.getInt("connection-timeout-ms") < 1000) throw new IllegalArgumentException("storage.mysql");
            if (!sql.isString("table-prefix") || !sql.getString("table-prefix").matches("[a-zA-Z0-9_]{0,57}")) {
                throw new IllegalArgumentException("storage.mysql.table-prefix");
            }
            for (String key : Arrays.asList("host", "database", "username")) {
                if (!sql.isString(key) || sql.getString(key).trim().isEmpty()) {
                    throw new IllegalArgumentException("storage.mysql." + key);
                }
            }
        }
        return next;
    }
}
