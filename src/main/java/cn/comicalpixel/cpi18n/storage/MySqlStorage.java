package cn.comicalpixel.cpi18n.storage;

import org.bukkit.configuration.ConfigurationSection;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.sql.Statement;
import java.util.UUID;

/**
 * 每条 FIFO 队列懒加载并复用一条连接，不跨队列并发使用 JDBC 连接。
 */
public final class MySqlStorage implements Storage {

    private final String url;
    private final String username;
    private final String password;
    private final String playersTable;
    private final int validationSeconds;
    private final Slot[] slots = new Slot[LocaleStorageIo.LANE_COUNT];
    private volatile boolean ready;
    private volatile boolean closed;

    public MySqlStorage(ConfigurationSection config) {
        String host = config.getString("host", "127.0.0.1");
        int port = config.getInt("port", 3306);
        String database = config.getString("database", "minecraft");
        this.username = config.getString("username", "root");
        this.password = config.getString("password", "");
        boolean useSsl = config.getBoolean("use-ssl", false);
        int timeout = Math.max(1000, config.getInt("connection-timeout-ms", 5000));
        this.validationSeconds = Math.min(5, timeout / 1000);
        for (int i = 0; i < slots.length; i++) slots[i] = new Slot();

        String prefix = sanitizePrefix(config.getString("table-prefix", "cpi18n_"));
        if (database == null || database.trim().isEmpty()) {
            throw new IllegalArgumentException("storage.mysql.database 不能为空");
        }
        this.playersTable = prefix + "players";

        this.url = "jdbc:mysql://" + host + ":" + port + "/" + database
                + "?useSSL=" + useSsl
                + "&allowPublicKeyRetrieval=true"
                + "&characterEncoding=UTF-8"
                + "&serverTimezone=UTC"
                + "&connectTimeout=" + timeout
                + "&socketTimeout=" + Math.max(timeout, 10000);
    }

    private static String sanitizePrefix(String prefix) {
        if (prefix == null) {
            return "cpi18n_";
        }
        return prefix.replaceAll("[^A-Za-z0-9_]", "");
    }

    @Override
    public synchronized void init() throws Exception {
        if (closed) throw new SQLException("MySQL 存储已关闭");
        if (ready) return;
        try {
            DriverManager.getDriver(url);
        } catch (SQLException missing) {
            Class.forName("com.mysql.cj.jdbc.Driver");
        }
        slots[0].execute(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS `" + playersTable + "` ("
                        + "`uuid` VARCHAR(36) NOT NULL,"
                        + "`locale` VARCHAR(16) NOT NULL,"
                        + "PRIMARY KEY (`uuid`)"
                        + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            }
            return null;
        });
        ready = true;
    }

    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private Slot slot(UUID uuid) throws SQLException {
        if (!ready || closed) throw new SQLException("MySQL 存储未初始化或已关闭");
        return slots[LocaleStorageIo.lane(uuid)];
    }

    private final class Slot {
        private Connection connection;

        synchronized <T> T execute(Work<T> work) throws SQLException {
            if (closed) throw new SQLException("MySQL 存储已关闭");
            if (connection != null) {
                try {
                    if (connection.isClosed() || !connection.isValid(validationSeconds)) discard();
                } catch (SQLException invalid) {
                    discard();
                }
            }
            // The socket can die between validation and execution. Only retry a broken reused
            // connection, at most once, and only for these idempotent operations.
            boolean reused = connection != null;
            for (;;) {
                if (connection == null) connection = DriverManager.getConnection(url, username, password);
                try {
                    return work.run(connection);
                } catch (SQLException failure) {
                    discard();
                    String state = failure.getSQLState();
                    if (!reused || closed || !(failure instanceof SQLRecoverableException
                            || failure instanceof SQLTransientConnectionException
                            || state != null && state.startsWith("08"))) throw failure;
                    reused = false;
                } catch (RuntimeException | LinkageError failure) {
                    discard();
                    throw failure;
                }
            }
        }

        synchronized void discard() {
            if (connection == null) return;
            try { connection.close(); }
            catch (SQLException ignored) { /* never reuse a broken connection */ }
            finally { connection = null; }
        }
    }

    @Override
    public String loadLocale(UUID uuid) throws SQLException {
        return slot(uuid).execute(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT `locale` FROM `" + playersTable + "` WHERE `uuid` = ?")) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? result.getString(1) : null;
                }
            }
        });
    }

    @Override
    public void saveLocale(UUID uuid, String locale) throws SQLException {
        slot(uuid).execute(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO `" + playersTable + "` (`uuid`, `locale`) VALUES (?, ?) "
                            + "ON DUPLICATE KEY UPDATE `locale` = VALUES(`locale`)")) {
                statement.setString(1, uuid.toString());
                statement.setString(2, locale);
                statement.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public void deleteLocale(UUID uuid) throws SQLException {
        slot(uuid).execute(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM `" + playersTable + "` WHERE `uuid` = ?")) {
                statement.setString(1, uuid.toString());
                statement.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (Slot slot : slots) slot.discard();
    }
}
