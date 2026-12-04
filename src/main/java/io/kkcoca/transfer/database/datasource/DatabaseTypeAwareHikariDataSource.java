package io.kkcoca.transfer.database.datasource;

import com.zaxxer.hikari.HikariDataSource;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.dialect.DatabaseTypeAwareDataSource;

import java.util.Objects;

/** Hikari DataSource retaining the database type resolved from the original JDBC URL. */
public final class DatabaseTypeAwareHikariDataSource extends HikariDataSource
        implements DatabaseTypeAwareDataSource {
    private final DatabaseType databaseType;

    public DatabaseTypeAwareHikariDataSource(DatabaseType databaseType) {
        this.databaseType = Objects.requireNonNull(databaseType, "数据库类型不能为空");
    }

    @Override
    public DatabaseType getDatabaseType() {
        return databaseType;
    }
}
