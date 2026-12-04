package io.kkcoca.transfer.database.dialect;

import java.sql.Types;

/**
 * 数据库类型统一枚举，作为 WP14 resolver/dialect/upgrade 的单一事实源。
 *
 * @author by AI.Coding
 * @date 2026-06-11
 */
public enum DatabaseType {
    /** Oracle 数据库。 */
    ORACLE(1000, 5000, 5000, 0, JdbcClobBindingMode.CHARACTER_STREAM),
    /** SQL Server 数据库。 */
    SQLSERVER(2000, 5000, 5000, 0, JdbcClobBindingMode.CHARACTER_STREAM),
    /** MySQL 数据库。 */
    MYSQL(5000, 5000, 5000, 0, JdbcClobBindingMode.CHARACTER_STREAM),
    /** 达梦数据库。 */
    DM(1000, 5000, 5000, 0, JdbcClobBindingMode.CHARACTER_STREAM),
    /** 人大金仓数据库。 */
    KINGBASE(5000, 5000, 5000, 0, JdbcClobBindingMode.CHARACTER_STREAM),
    /** PostgreSQL 数据库。 */
    POSTGRESQL(5000, 5000, 5000, 0, JdbcClobBindingMode.CHARACTER_STREAM),
    /** Oscar（神通）数据库。 */
    OSCAR(1000, 5000, 5000, 0, JdbcClobBindingMode.CHARACTER_STREAM),
    /** 南大通用数据库。 */
    GBASE(5000, 250, 100, 8000, JdbcClobBindingMode.TYPED_OBJECT),
    /** 海量数据库，使用 PostgreSQL 脚本内容。 */
    VASTBASE(5000, 5000, 5000, 0, JdbcClobBindingMode.CHARACTER_STREAM),
    /** SQLite 测试类型，仅用于测试控制表初始化路径。 */
    SQLITE(900, 5000, 5000, 0, JdbcClobBindingMode.CHARACTER_STREAM);

    /** GBase 宽 VARCHAR 读取投影的最小声明长度。 */
    private static final int GBASE_WIDE_VARCHAR_MIN_LENGTH = 1024;
    /** GBase LVARCHAR 可安全承载的最大字符长度。 */
    private static final int GBASE_LVARCHAR_MAX_LENGTH = 32739;
    /** GBase 小 CLOB 通过普通字符串协议写入时的参数表达式。 */
    private static final String GBASE_SMALL_CLOB_PARAMETER = "CAST(? AS VARCHAR(32739))";
    /** 推荐的单次 IN 查询值数量。 */
    private final int recommendedInBatchSize;
    /** 不含 LOB 字段时 Writer 单次 executeBatch 的最大记录数量。 */
    private final int maxWriterJdbcBatchSize;
    /** 包含 LOB 字段时 Writer 单次 executeBatch 的最大记录数量。 */
    private final int maxLobWriterJdbcBatchSize;
    /** 可安全内联读取的 CLOB 字符数阈值，0 表示不启用。 */
    private final int inlineClobCharacterLimit;
    /** JDBC CLOB 字符串绑定模式。 */
    private final JdbcClobBindingMode clobBindingMode;
    DatabaseType(int recommendedInBatchSize, int maxWriterJdbcBatchSize,
            int maxLobWriterJdbcBatchSize, int inlineClobCharacterLimit,
            JdbcClobBindingMode clobBindingMode) {
        this.recommendedInBatchSize = recommendedInBatchSize;
        this.maxWriterJdbcBatchSize = maxWriterJdbcBatchSize;
        this.maxLobWriterJdbcBatchSize = maxLobWriterJdbcBatchSize;
        this.inlineClobCharacterLimit = inlineClobCharacterLimit;
        this.clobBindingMode = clobBindingMode;
    }

    /**
     * 获取当前数据库推荐的单次 IN 查询值数量。
     *
     * @return 推荐值数量
     */
    public int getRecommendedInBatchSize() {
        return recommendedInBatchSize;
    }

    /**
     * 获取不含 LOB 字段时 Writer 单次 executeBatch 的最大记录数量。
     *
     * @return 最大记录数量
     */
    public int getMaxWriterJdbcBatchSize() {
        return maxWriterJdbcBatchSize;
    }

    /**
     * 根据目标表是否包含 LOB 字段获取 Writer 单次 executeBatch 的最大记录数量。
     *
     * @param containsLobColumn 目标表是否包含 CLOB、NCLOB 或 BLOB 字段
     * @return 当前表结构对应的最大记录数量
     */
    public int getMaxWriterJdbcBatchSize(boolean containsLobColumn) {
        return containsLobColumn ? maxLobWriterJdbcBatchSize : maxWriterJdbcBatchSize;
    }

    /** 获取可安全内联读取的 CLOB 字符数阈值。 */
    public int getInlineClobCharacterLimit() {
        return inlineClobCharacterLimit;
    }

    /** 是否支持把小 CLOB 正文通过普通字符协议内联读取。 */
    public boolean supportsInlineClobRead() {
        return inlineClobCharacterLimit > 0;
    }

    /** 构造小 CLOB 正文的安全内联投影，调用方须先完成列名校验。 */
    public String buildInlineClobProjection(String columnName) {
        requireInlineClobReadSupport();
        return "substr(" + columnName + ",1," + inlineClobCharacterLimit + ") as " + columnName;
    }

    /** 构造仅读取阈值加一字符的长度表达式，用于区分小 CLOB 与大 CLOB。 */
    public String buildInlineClobLengthExpression(String columnName) {
        requireInlineClobReadSupport();
        return "length(substr(" + columnName + ",1," + (inlineClobCharacterLimit + 1) + "))";
    }

    private void requireInlineClobReadSupport() {
        if (!supportsInlineClobRead()) {
            throw new IllegalStateException(name() + "不支持CLOB内联读取");
        }
    }

    /** 是否支持把宽 VARCHAR 投影为数据库的轻量变长字符类型读取。 */
    public boolean supportsWideVarcharReadProjection() {
        return this == GBASE;
    }

    /** 判断指定 JDBC 字段是否应启用宽 VARCHAR 读取投影。 */
    public boolean shouldProjectWideVarchar(int jdbcType, int columnSize) {
        return supportsWideVarcharReadProjection()
                && jdbcType == Types.VARCHAR
                && columnSize >= GBASE_WIDE_VARCHAR_MIN_LENGTH
                && columnSize <= GBASE_LVARCHAR_MAX_LENGTH;
    }

    /**
     * 构造宽 VARCHAR 的读取投影，调用方须先完成列名校验。
     *
     * @param columnName 真实数据库列名
     * @param columnSize 字段声明长度
     * @return 保持原列别名的读取投影
     */
    public String buildWideVarcharReadProjection(String columnName, int columnSize) {
        if (!shouldProjectWideVarchar(Types.VARCHAR, columnSize)) {
            throw new IllegalArgumentException(name() + "不支持该VARCHAR读取投影，长度=" + columnSize);
        }
        return "cast(" + columnName + " as lvarchar(" + columnSize + ")) as " + columnName;
    }

    /**
     * 获取 JDBC CLOB 字符串绑定模式。
     *
     * @return CLOB 绑定模式
     */
    public JdbcClobBindingMode getClobBindingMode() {
        return clobBindingMode;
    }

    /** 是否支持通过普通字符串参数和服务端 CAST 写入小 CLOB。 */
    public boolean supportsSmallClobStringWrite() {
        return this == GBASE;
    }

    /** 获取普通字符串协议可承载的 CLOB 字符数上限。 */
    public int getSmallClobWriteCharacterLimit() {
        requireSmallClobStringWriteSupport();
        return inlineClobCharacterLimit;
    }

    /** 获取小 CLOB 普通字符串写入的 SQL 参数表达式。 */
    public String buildSmallClobWriteParameterExpression() {
        requireSmallClobStringWriteSupport();
        return GBASE_SMALL_CLOB_PARAMETER;
    }

    private void requireSmallClobStringWriteSupport() {
        if (!supportsSmallClobStringWrite()) {
            throw new IllegalStateException(name() + "不支持小CLOB字符串写入");
        }
    }

}
