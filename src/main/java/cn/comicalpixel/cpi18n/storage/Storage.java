package cn.comicalpixel.cpi18n.storage;

import java.util.UUID;

/**
 * 玩家语言的持久化接口。
 */
public interface Storage extends AutoCloseable {

    void init() throws Exception;

    String loadLocale(UUID uuid) throws Exception;

    void saveLocale(UUID uuid, String locale) throws Exception;

    @Override
    void close();
}
