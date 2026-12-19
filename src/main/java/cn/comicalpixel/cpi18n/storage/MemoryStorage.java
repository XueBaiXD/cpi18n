package cn.comicalpixel.cpi18n.storage;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MySQL 不可用时的内存存储。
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
    public void close() {
    }
}
