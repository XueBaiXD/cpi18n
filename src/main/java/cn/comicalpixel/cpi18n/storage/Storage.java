package cn.comicalpixel.cpi18n.storage;

import java.util.UUID;

/**
 * 玩家语言的持久化接口。
 */
public interface Storage extends AutoCloseable {

    void init() throws Exception;

    String loadLocale(UUID uuid) throws Exception;

    void saveLocale(UUID uuid, String locale) throws Exception;

    /** Remove a manual choice. Deleting an absent record is a success. */
    default void deleteLocale(UUID uuid) throws Exception {
        throw new UnsupportedOperationException("此语言存储不支持删除偏好");
    }

    @Override
    void close();
}
