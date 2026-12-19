package cn.comicalpixel.cpi18n.lang;

import java.io.Reader;
import java.io.IOException;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Dictionary keys are literal text, including dots. */
public final class DictionaryFile {
    private DictionaryFile() { }

    public static YamlConfiguration empty() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().pathSeparator('\u001f');
        return yaml;
    }

    public static YamlConfiguration read(Reader reader) throws Exception {
        YamlConfiguration yaml = empty();
        yaml.load(reader);
        return yaml;
    }

    /** Unlike the legacy glossary this file is editable: never silently discard malformed rows. */
    public static YamlConfiguration readOverlay(Reader reader) throws IOException {
        Node root = new Yaml().compose(reader);
        if (!(root instanceof MappingNode)) throw new IOException("增量词典必须是映射");
        YamlConfiguration yaml = empty();
        for (NodeTuple group : ((MappingNode) root).getValue()) {
            String name = uniqueKey(group, yaml);
            Node node = group.getValueNode();
            if ("replace-base".equals(name)) {
                String flag = requiredText(node);
                if (!flag.matches("(?i)true|false|yes|no|on|off")) throw new IOException("replace-base 必须是布尔值");
                yaml.set(name, flag.matches("(?i)true|yes|on"));
                continue;
            }
            if (!"entries".equals(name) || !(node instanceof MappingNode))
                throw new IOException("增量词典需要 entries 映射，可选 replace-base");
            ConfigurationSection entries = yaml.createSection(name);
            for (NodeTuple pair : ((MappingNode) node).getValue()) {
                String key = uniqueKey(pair, entries);
                Node value = pair.getValueNode();
                if (value instanceof MappingNode) {
                    ConfigurationSection row = entries.createSection(key);
                    for (NodeTuple field : ((MappingNode) value).getValue()) {
                        row.set(uniqueKey(field, row), requiredText(field.getValueNode()));
                    }
                    if (!row.isString("zh_cn")) throw new IOException("词条缺少 zh_cn: " + key);
                } else {
                    entries.set(key, requiredText(value));
                }
            }
        }
        if (!yaml.isConfigurationSection("entries")) throw new IOException("增量词典缺少 entries 分组");
        return yaml;
    }

    private static String uniqueKey(NodeTuple pair, ConfigurationSection section) throws IOException {
        String key = requiredText(pair.getKeyNode());
        if (section.contains(key)) throw new IOException("增量词典中有重复键: " + key);
        return key;
    }

    private static String requiredText(Node node) throws IOException {
        String text = literal(node);
        if (text == null || Tag.NULL.equals(node.getTag()) || text.trim().isEmpty() || text.indexOf('\u001f') >= 0 || text.indexOf('\0') >= 0)
            throw new IOException("增量词典的键和译文必须是非空标量");
        return text;
    }

    /** Read scalar spelling before YAML 1.1 can collapse yes/on/true into one boolean key. */
    public static YamlConfiguration readTerms(Reader reader) throws Exception {
        Node root = new Yaml().compose(reader);
        YamlConfiguration terms = empty();
        if (root == null) return terms;
        if (!(root instanceof MappingNode)) throw new IOException("术语表必须是映射");
        boolean oldTrue = false, oldFalse = false;
        for (NodeTuple pair : ((MappingNode) root).getValue()) {
            String key = literal(pair.getKeyNode());
            if (key == null || key.trim().isEmpty() || key.indexOf('\u001f') >= 0) continue;
            Node value = pair.getValueNode();
            if (value instanceof ScalarNode && !Tag.NULL.equals(value.getTag())) {
                // No explicit English edit: let the caller distinguish a scalar from an en override.
                terms.createSection(key).set("zh_cn", literal(value));
                continue;
            }
            if (!(value instanceof MappingNode)) continue;
            MappingNode mapping = (MappingNode) value;
            String zh = literal(field(mapping, "zh_cn"));
            Node en = field(mapping, "en");
            if (en != null && Tag.BOOL.equals(en.getTag())) {
                if ("true".equals(key) && "true".equals(literal(en))) oldTrue = true;
                if ("false".equals(key) && "false".equals(literal(en))) oldFalse = true;
            }
            // These second definitions shipped in 1.3.5. Prefer the earlier translation (including local edits).
            if (terms.contains(key) && (("on".equals(key) && "在".equals(zh)) ||
                    ("paper".equals(key) && "Paper".equals(zh)))) continue;
            copyMapping(mapping, terms.createSection(key), 0);
        }
        if (oldTrue && oldFalse && !terms.contains("on") && !terms.contains("off")
                && !terms.contains("yes") && !terms.contains("no")) {
            // A previous Bukkit save irreversibly merged six rows. Repair only recognizable stock values.
            restore(terms, "true", "True", "在", "是");
            restore(terms, "false", "False", "关闭", "否");
            restore(terms, "yes", "Yes", null, "是");
            restore(terms, "no", "No", null, "否");
            restore(terms, "on", "On", null, "开启");
            restore(terms, "off", "Off", null, "关闭");
            ConfigurationSection paper = terms.getConfigurationSection("paper");
            if (paper != null && "Paper".equals(paper.get("en")) && "Paper".equals(paper.get("zh_cn")))
                paper.set("zh_cn", "纸");
        }
        return canonicalTerms(terms);
    }

    private static String literal(Node node) {
        return node instanceof ScalarNode ? ((ScalarNode) node).getValue() : null;
    }

    private static Node field(MappingNode entry, String name) {
        for (NodeTuple pair : entry.getValue())
            if (name.equals(literal(pair.getKeyNode()))) return pair.getValueNode();
        return null;
    }

    private static void copyMapping(MappingNode map, ConfigurationSection target, int depth) throws IOException {
        if (depth > 32) throw new IOException("术语表嵌套过深");
        for (NodeTuple field : map.getValue()) {
            String name = literal(field.getKeyNode());
            if (name == null || name.isEmpty() || name.indexOf('\u001f') >= 0) continue;
            Node value = field.getValueNode();
            if (value instanceof MappingNode) copyMapping((MappingNode) value, target.createSection(name), depth + 1);
            else if (value instanceof ScalarNode && !Tag.NULL.equals(value.getTag())) target.set(name, literal(value));
        }
    }

    private static void restore(YamlConfiguration terms, String key, String en, String lost, String fallback) {
        ConfigurationSection entry = terms.getConfigurationSection(key);
        if (entry == null) entry = terms.createSection(key);
        entry.set("en", en);
        if (!entry.contains("zh_cn") || entry.getString("zh_cn").equals(lost)) entry.set("zh_cn", fallback);
    }

    /** Older /terms add versions wrote one top-level "terms" map of source to translation. */
    public static YamlConfiguration canonicalTerms(YamlConfiguration yaml) {
        ConfigurationSection old = yaml.getConfigurationSection("terms");
        if (old == null || yaml.getKeys(false).size() != 1) return yaml;
        boolean hasWordTerms = old.isString("zh_cn");
        if (hasWordTerms && old.getKeys(false).stream().allMatch(key -> "en".equals(key) || "zh_cn".equals(key))) {
            return yaml;
        }
        YamlConfiguration result = empty();
        if (hasWordTerms) {
            ConfigurationSection entry = result.createSection("terms");
            entry.set("en", old.getString("en", "terms"));
            entry.set("zh_cn", old.getString("zh_cn"));
        }
        copyLegacy(old, "", result, hasWordTerms);
        return result;
    }

    private static void copyLegacy(ConfigurationSection old, String prefix, YamlConfiguration result, boolean skipMetadata) {
        for (Map.Entry<String, Object> value : old.getValues(false).entrySet()) {
            String key = value.getKey();
            if (skipMetadata && ("en".equals(key) || "zh_cn".equals(key))) continue;
            String source = prefix + key;
            if (value.getValue() instanceof ConfigurationSection) {
                copyLegacy((ConfigurationSection) value.getValue(), source + ".", result, false);
            } else if (value.getValue() instanceof String) {
                put(result, source, (String) value.getValue());
            }
        }
    }

    public static void put(YamlConfiguration yaml, String source, String translation) {
        ConfigurationSection entry = yaml.getConfigurationSection(source);
        if (entry == null) entry = yaml.createSection(source);
        if (!entry.contains("en")) entry.set("en", source);
        entry.set("zh_cn", translation);
    }
}
