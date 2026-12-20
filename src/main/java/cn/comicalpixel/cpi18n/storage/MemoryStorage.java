package cn.comicalpixel.cpi18n.storage;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 仅在本次运行中保留玩家的手选语言。
 */
public final class MemoryStorage implements Storage {

    private final Map<UUID, String> locales = new ConcurrentHashMap<UUID, String>();

    @Override
    public void init() {
    }

    @Override
    public String loadLocale(UUID uuid) {
        return locales.get(uuid);
    }

    @Override
    public void saveLocale(UUID uuid, String locale) {
        locales.put(uuid, locale);
    }

    @Override
    public void deleteLocale(UUID uuid) {
        locales.remove(uuid);
    }

    @Override
    public void close() {
    }
}
