package cn.comicalpixel.cpi18n.storage;

import org.bukkit.configuration.ConfigurationSection;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

/**
 * 基于 JDBC 的 MySQL 存储实现（每次操作独立连接，简单可靠）。
 */
public final class MySqlStorage implements Storage {

    private final String url;
    private final String username;
    private final String password;
    private final String playersTable;

    public MySqlStorage(ConfigurationSection config) {
        String host = config.getString("host", "127.0.0.1");
        int port = config.getInt("port", 3306);
        String database = config.getString("database", "minecraft");
        this.username = config.getString("username", "root");
        this.password = config.getString("password", "");
        boolean useSsl = config.getBoolean("use-ssl", false);
        int timeout = Math.max(1000, config.getInt("connection-timeout-ms", 5000));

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
    public void init() throws Exception {
        Class.forName("com.mysql.cj.jdbc.Driver");
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS `" + playersTable + "` ("
                    + "`uuid` VARCHAR(36) NOT NULL,"
                    + "`locale` VARCHAR(16) NOT NULL,"
                    + "PRIMARY KEY (`uuid`)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        }
    }

    private Connection open() throws Exception {
        return DriverManager.getConnection(url, username, password);
    }

    @Override
    public String loadLocale(UUID uuid) throws Exception {
        try (Connection connection = open();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT `locale` FROM `" + playersTable + "` WHERE `uuid` = ?")) {
            statement.setString(1, uuid.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getString(1) : null;
            }
        }
    }

    @Override
    public void saveLocale(UUID uuid, String locale) throws Exception {
        try (Connection connection = open();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO `" + playersTable + "` (`uuid`, `locale`) VALUES (?, ?) "
                             + "ON DUPLICATE KEY UPDATE `locale` = VALUES(`locale`)")) {
            statement.setString(1, uuid.toString());
            statement.setString(2, locale);
            statement.executeUpdate();
        }
    }

    @Override
    public void close() {
        // 无长连接需要释放
    }
}
