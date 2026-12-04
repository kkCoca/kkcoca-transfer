package io.kkcoca.transfer.database.bootstrap.supplement.model;

/**
 * 单个结构差异项，表达差异类型、来源对象和安全等级。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class SchemaDiff {

    /** 差异类型。 */
    private final SchemaDiffType type;

    /** 表名。 */
    private final String tableName;

    /** 来源表结构。 */
    private final LogicalTable sourceTable;

    /** 来源字段结构。 */
    private final LogicalColumn sourceColumn;

    /** 来源索引结构。 */
    private final LogicalIndex sourceIndex;

    /** 是否可自动执行。 */
    private final boolean safe;

    /** 是否阻断本次准备或升级。 */
    private final boolean blocking;

    /** 不安全或阻断原因。 */
    private final String unsafeReason;

    /**
     * 创建结构差异项。
     *
     * @param type 差异类型
     * @param tableName 表名
     * @param sourceTable 来源表结构
     * @param sourceColumn 来源字段结构
     * @param sourceIndex 来源索引结构
     * @param safe 是否可自动执行
     * @param blocking 是否阻断本次准备或升级
     * @param unsafeReason 不安全或阻断原因
     */
    public SchemaDiff(SchemaDiffType type, String tableName, LogicalTable sourceTable, LogicalColumn sourceColumn,
            LogicalIndex sourceIndex, boolean safe, boolean blocking, String unsafeReason) {
        this.type = type;
        this.tableName = tableName;
        this.sourceTable = sourceTable;
        this.sourceColumn = sourceColumn;
        this.sourceIndex = sourceIndex;
        this.safe = safe;
        this.blocking = blocking;
        this.unsafeReason = unsafeReason;
    }

    /**
     * 创建安全缺表差异。
     *
     * @param sourceTable 来源表结构
     * @return 安全缺表差异
     */
    public static SchemaDiff missingTable(LogicalTable sourceTable) {
        return missingTable(sourceTable.getLogicalName(), sourceTable);
    }

    /**
     * 创建安全缺表差异，并指定目标库应创建的逻辑表名。
     *
     * @param targetTableName 目标库待创建表名
     * @param sourceTable 来源表结构
     * @return 安全缺表差异
     */
    public static SchemaDiff missingTable(String targetTableName, LogicalTable sourceTable) {
        return new SchemaDiff(SchemaDiffType.MISSING_TABLE, targetTableName, sourceTable, null, null,
                true, false, null);
    }

    /**
     * 创建安全缺字段差异。
     *
     * @param tableName 表名
     * @param sourceColumn 来源字段结构
     * @return 安全缺字段差异
     */
    public static SchemaDiff missingColumn(String tableName, LogicalColumn sourceColumn) {
        return new SchemaDiff(SchemaDiffType.MISSING_COLUMN, tableName, null, sourceColumn, null,
                true, false, null);
    }

    /**
     * 创建安全缺索引差异。
     *
     * @param tableName 表名
     * @param sourceIndex 来源索引结构
     * @return 安全缺索引差异
     */
    public static SchemaDiff missingIndex(String tableName, LogicalIndex sourceIndex) {
        return new SchemaDiff(SchemaDiffType.MISSING_INDEX, tableName, null, null, sourceIndex,
                true, false, null);
    }

    /**
     * 创建阻断差异。
     *
     * @param type 差异类型
     * @param tableName 表名
     * @param reason 阻断原因
     * @return 阻断差异
     */
    public static SchemaDiff blocking(SchemaDiffType type, String tableName, String reason) {
        return new SchemaDiff(type, tableName, null, null, null, false, true, reason);
    }

    /**
     * 创建非阻断危险差异。
     *
     * @param type 差异类型
     * @param tableName 表名
     * @param reason 跳过原因
     * @return 非阻断危险差异
     */
    public static SchemaDiff unsafe(SchemaDiffType type, String tableName, String reason) {
        return new SchemaDiff(type, tableName, null, null, null, false, false, reason);
    }

    /**
     * 获取差异类型。
     *
     * @return 差异类型
     */
    public SchemaDiffType getType() {
        return type;
    }

    /**
     * 获取表名。
     *
     * @return 表名
     */
    public String getTableName() {
        return tableName;
    }

    /**
     * 获取来源表结构。
     *
     * @return 来源表结构
     */
    public LogicalTable getSourceTable() {
        return sourceTable;
    }

    /**
     * 获取来源字段结构。
     *
     * @return 来源字段结构
     */
    public LogicalColumn getSourceColumn() {
        return sourceColumn;
    }

    /**
     * 获取来源索引结构。
     *
     * @return 来源索引结构
     */
    public LogicalIndex getSourceIndex() {
        return sourceIndex;
    }

    /**
     * 判断差异是否可自动执行。
     *
     * @return true 表示可自动执行
     */
    public boolean isSafe() {
        return safe;
    }

    /**
     * 判断差异是否阻断本次流程。
     *
     * @return true 表示阻断
     */
    public boolean isBlocking() {
        return blocking;
    }

    /**
     * 获取不安全或阻断原因。
     *
     * @return 不安全或阻断原因
     */
    public String getUnsafeReason() {
        return unsafeReason;
    }
}
