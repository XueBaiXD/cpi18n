package cn.comicalpixel.cpi18n.lang;

import org.bukkit.Material;

import java.util.Collections;
import java.util.Map;

/**
 * 单个语言的元数据与内置消息。
 */
public final class LocaleDefinition {

    private final String code;
    private final String displayName;
    private final String description;
    private final Material icon;
    private final Map<String, String> messages;

    public LocaleDefinition(String code, String displayName, String description, Material icon,
                            Map<String, String> messages) {
        this.code = code;
        this.displayName = displayName;
        this.description = description;
        this.icon = icon;
        this.messages = Collections.unmodifiableMap(messages);
    }

    public String getCode() {
        return code;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }

    public Material getIcon() {
        return icon;
    }

    public Map<String, String> getMessages() {
        return messages;
    }

    public boolean hasMessage(String key) {
        return messages.containsKey(key);
    }

    /**
     * @return 原始消息文本（未转换颜色代码），不存在时返回 null
     */
    public String message(String key) {
        return messages.get(key);
    }
}
