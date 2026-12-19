package net.bai.cpi18n.translate;

import cn.comicalpixel.cpi18n.lang.DictionaryFile;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Module defaults only. Never change the operator's Configuration or the extracted files. */
public final class ServerProfile {
    private static final Map<String, List<String>> PRESETS = new HashMap<>();
    static {
        PRESETS.put("general", Collections.emptyList());
        PRESETS.put("custom", Collections.emptyList());
        PRESETS.put("prison", Arrays.asList("economy", "enchantments", "prison"));
        PRESETS.put("bedwars", Arrays.asList("pvp", "bedwars"));
        PRESETS.put("skywars", Arrays.asList("pvp", "skywars"));
        PRESETS.put("survival", Arrays.asList("economy", "enchantments"));
    }

    private ServerProfile() { }

    public static String normalize(String name) {
        String id = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        return PRESETS.containsKey(id) ? id : "general";
    }

    public static List<String> modules(ConfigurationSection config) {
        String profile = normalize(config.getString("translation.server-profile"));
        Set<String> enabled = new LinkedHashSet<>(PRESETS.get(profile));
        // A repeated module moves to the end, even if already in the preset. Keep unknown
        // IDs visible to FeatureManager's allowlist and diagnostics; never use them as paths here.
        for (String name : config.getStringList("translation.dictionary.modules")) {
            String id = name.trim().toLowerCase(Locale.ROOT);
            enabled.remove(id);
            enabled.add(id);
        }
        return new ArrayList<>(enabled);
    }

    // prison.yml is append-only: the first 47 keys are the complete 1.5.0 module.
    private static final int PRISON_150 = 47;

    public static YamlConfiguration upgradeModule(Plugin plugin, String id, YamlConfiguration disk) throws Exception {
        if (!"prison".equals(id) || disk.getKeys(false).size() != PRISON_150) return disk;
        YamlConfiguration bundled;
        try (InputStream stream = plugin.getResource("dictionary/modules/prison.yml")) {
            if (stream == null) return disk;
            bundled = DictionaryFile.readTerms(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        List<String> keys = new ArrayList<>(bundled.getKeys(false));
        if (keys.size() <= PRISON_150) return disk;
        Set<String> existing = new LinkedHashSet<>();
        for (String key : disk.getKeys(false)) existing.add(CustomTerms.normalize(key));
        if (!existing.containsAll(keys.subList(0, PRISON_150))) return disk;

        // Put defaults first so even an operator's reverse alias wins. Copy complete rows,
        // not individual translations: an edited zh_cn may intentionally omit zh_tw.
        YamlConfiguration merged = DictionaryFile.empty();
        for (String key : keys.subList(PRISON_150, keys.size())) {
            merged.createSection(key, bundled.getConfigurationSection(key).getValues(false));
        }
        for (String key : disk.getKeys(false)) {
            ConfigurationSection row = disk.getConfigurationSection(key);
            if (row == null) merged.set(key, disk.get(key));
            else merged.createSection(key, row.getValues(false));
        }
        return merged;
    }
}
