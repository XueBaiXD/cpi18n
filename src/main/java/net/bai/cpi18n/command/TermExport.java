package net.bai.cpi18n.command;

import cn.comicalpixel.cpi18n.lang.DictionaryFile;
import cn.comicalpixel.cpi18n.translate.RemoteTranslator;
import net.bai.cpi18n.FeatureManager.TermLayer;
import net.bai.cpi18n.translate.CustomTerms;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Rebuild only the editable rows, not comments, arbitrary metadata, operator settings or merged defaults. */
final class TermExport {
    final String file;
    final int count;

    private TermExport(String file, int count) {
        this.file = file;
        this.count = count;
    }

    static TermExport save(Path data, List<TermLayer> layers, long timestamp) throws IOException {
        TermLayer custom = null;
        for (TermLayer layer : layers) if ("custom".equals(layer.name)) custom = layer;
        if (custom == null || custom.unreadable || !custom.invalid.isEmpty()) throw new IOException();
        if (custom.rows.isEmpty()) return null;

        YamlConfiguration yaml = DictionaryFile.empty(); // literal dots, including in source names
        ConfigurationSection entries = yaml.createSection("entries");
        Set<String> seen = new HashSet<>();
        for (CustomTerms.Entry term : custom.rows) {
            if (!seen.add(CustomTerms.normalize(term.source)) || RemoteTranslator.isSensitive(term.source)
                    || RemoteTranslator.isSensitive(term.simplified) || RemoteTranslator.isSensitive(term.english)
                    || RemoteTranslator.isSensitive(term.traditional)) throw new IOException();
            ConfigurationSection row = entries.createSection(term.source);
            row.set("zh_cn", term.simplified);
            row.set("en", term.english);
            if (term.traditional != null) row.set("zh_tw", term.traditional);
        }
        byte[] bytes = yaml.saveToString().getBytes(StandardCharsets.UTF_8);
        Path directory = data.toRealPath().resolve("exports");
        try {
            Files.createDirectory(directory);
        } catch (FileAlreadyExistsException exists) {
            // Verify existing directories too, including junctions on Windows.
        }
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || !directory.toRealPath().equals(directory)) {
            throw new IOException();
        }
        // No user-supplied path and no check-then-overwrite window. A same-millisecond collision is harmless.
        for (int i = 0; i < 10; i++) {
            String name = "terms-custom-" + timestamp + (i == 0 ? "" : "-" + i) + ".yml";
            Path path = directory.resolve(name);
            OutputStream created;
            try {
                created = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            } catch (FileAlreadyExistsException collision) {
                continue;
            }
            try (OutputStream out = created) {
                out.write(bytes);
            } catch (IOException failure) {
                Files.deleteIfExists(path);
                throw failure;
            }
            return new TermExport(name, custom.rows.size());
        }
        throw new IOException();
    }
}
