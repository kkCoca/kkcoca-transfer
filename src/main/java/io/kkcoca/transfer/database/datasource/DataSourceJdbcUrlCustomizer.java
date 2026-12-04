package io.kkcoca.transfer.database.datasource;

import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.dialect.UnsupportedDatabaseException;
import org.springframework.util.StringUtils;

import java.util.Locale;

/** Applies safe JDBC batch performance defaults without overriding user parameters. */
public final class DataSourceJdbcUrlCustomizer {
    private static final String MYSQL_REWRITE_BATCHED_STATEMENTS = "rewriteBatchedStatements";
    private static final String POSTGRESQL_REWRITE_BATCHED_INSERTS = "reWriteBatchedInserts";
    private static final DatabaseResolver DATABASE_RESOLVER = new DatabaseResolver();

    private DataSourceJdbcUrlCustomizer() { }

    public static String customize(String jdbcUrl) {
        if (!StringUtils.hasText(jdbcUrl)) return jdbcUrl;
        DatabaseType type;
        try { type = DATABASE_RESOLVER.resolveJdbcUrl(jdbcUrl); }
        catch (UnsupportedDatabaseException e) { return jdbcUrl; }
        if (type == DatabaseType.MYSQL) return appendIfAbsent(jdbcUrl, MYSQL_REWRITE_BATCHED_STATEMENTS, "rewriteBatchedStatements=true");
        if (type == DatabaseType.POSTGRESQL || type == DatabaseType.KINGBASE) return appendIfAbsent(jdbcUrl, POSTGRESQL_REWRITE_BATCHED_INSERTS, "reWriteBatchedInserts=true");
        return jdbcUrl;
    }

    private static String appendIfAbsent(String url, String name, String parameter) {
        int queryStart = url.indexOf('?');
        if (queryStart >= 0 && queryStart < url.length() - 1) {
            String normalized = name.toLowerCase(Locale.ROOT);
            for (String token : url.substring(queryStart + 1).split("&")) {
                int equals = token.indexOf('=');
                String tokenName = equals >= 0 ? token.substring(0, equals) : token;
                if (normalized.equals(tokenName.trim().toLowerCase(Locale.ROOT))) return url;
            }
        }
        if (url.endsWith("?") || url.endsWith("&")) return url + parameter;
        return url + (url.indexOf('?') >= 0 ? "&" : "?") + parameter;
    }
}
