package io.assay.store.jdbc;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Properties;

/**
 * Opens a JDBC connection for the repositories in this package.
 *
 * <p>References to the result store's public {@code ConnectionFactory} from package-private
 * collaborators would make the repositories depend back on the facade; this top-level contract
 * keeps the dependency direction facade → repositories.
 */
@FunctionalInterface
interface JdbcConnectionFactory {

    Connection open() throws SQLException;

    static JdbcConnectionFactory fromUrl(String url) {
        Properties properties = new Properties();
        copyEnvironment(properties, "ASSAY_DB_USER", "user");
        copyEnvironment(properties, "ASSAY_DB_PASSWORD", "password");
        String normalized = normalizeUrl(url);
        return () -> DriverManager.getConnection(normalized, properties);
    }

    // Keep H2 file databases open between operations unless the caller specified a delay.
    private static String normalizeUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("jdbc:h2:file:") || lower.contains("db_close_delay")) {
            return url;
        }
        return url + (url.endsWith(";") ? "" : ";") + "DB_CLOSE_DELAY=-1";
    }

    private static void copyEnvironment(Properties properties, String environment, String property) {
        String value = System.getenv(environment);
        if (value != null && !value.isBlank()) {
            properties.setProperty(property, value);
        }
    }
}
