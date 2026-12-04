package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.database.dialect.DatabaseType;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** 不存在时写入策略注册表。 */
public final class InsertIfAbsentDialects {

    private static final InsertIfAbsentDialect DEFAULT_DIALECT =
            new DefaultInsertIfAbsentDialect();
    private static final Map<DatabaseType, InsertIfAbsentDialect> DIALECTS;

    static {
        Map<DatabaseType, InsertIfAbsentDialect> dialects =
                new EnumMap<DatabaseType, InsertIfAbsentDialect>(DatabaseType.class);
        dialects.put(DatabaseType.MYSQL, new MysqlInsertIfAbsentDialect());
        dialects.put(DatabaseType.ORACLE, new OracleInsertIfAbsentDialect());
        dialects.put(DatabaseType.SQLSERVER, new SqlServerInsertIfAbsentDialect());
        dialects.put(DatabaseType.DM, new DmInsertIfAbsentDialect());
        dialects.put(DatabaseType.POSTGRESQL, new PostgresqlInsertIfAbsentDialect());
        dialects.put(DatabaseType.KINGBASE, new KingbaseInsertIfAbsentDialect());
        dialects.put(DatabaseType.OSCAR, new OscarInsertIfAbsentDialect());
        dialects.put(DatabaseType.GBASE, new GbaseInsertIfAbsentDialect());
        dialects.put(DatabaseType.VASTBASE, new VastbaseInsertIfAbsentDialect());
        dialects.put(DatabaseType.SQLITE, new SqliteInsertIfAbsentDialect());
        DIALECTS = Collections.unmodifiableMap(dialects);
    }

    private InsertIfAbsentDialects() {
    }

    /** 获取目标数据库的写入策略，未适配时使用兼容实现。 */
    public static InsertIfAbsentDialect get(DatabaseType databaseType) {
        InsertIfAbsentDialect dialect = DIALECTS.get(databaseType);
        return dialect == null ? DEFAULT_DIALECT : dialect;
    }
}
