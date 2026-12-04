package io.kkcoca.transfer.database.bootstrap.supplement.compare;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalColumn;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalIndex;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalTable;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiff;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiffType;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 默认结构比较器，按非破坏性补齐白名单输出差异。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class DefaultSchemaComparator implements SchemaComparator {

    /**
     * 比较来源库和目标库结构。
     *
     * @param sourceSchema 来源库结构
     * @param targetSchema 目标库结构
     * @return 差异列表
     */
    @Override
    public List<SchemaDiff> compare(LogicalSchema sourceSchema, LogicalSchema targetSchema) {
        List<SchemaDiff> diffs = new ArrayList<SchemaDiff>();
        if (Objects.isNull(sourceSchema) || Objects.isNull(targetSchema)) {
            diffs.add(SchemaDiff.blocking(SchemaDiffType.UNSUPPORTED_CHANGE, "",
                    "结构比较失败：来源库或目标库结构为空"));
            return diffs;
        }
        for (LogicalTable sourceTable : sourceSchema.getTables().values()) {
            LogicalTable targetTable = targetSchema.getTable(sourceTable.getLogicalName());
            if (Objects.isNull(targetTable)) {
                // 目标表不存在时按业务逻辑名建表，不能复制源库可能不同的物理大小写规则。
                diffs.add(SchemaDiff.missingTable(sourceTable.getLogicalName(), sourceTable));
                appendMissingIndexes(sourceTable, sourceTable.getLogicalName(), diffs);
                continue;
            }
            compareColumns(sourceTable, targetTable, diffs);
            compareTargetExtraColumns(sourceTable, targetTable, diffs);
            compareIndexes(sourceTable, targetTable, diffs);
            compareTargetExtraIndexes(sourceTable, targetTable, diffs);
        }
        return diffs;
    }

    /**
     * 缺表场景下追加来源表索引差异。
     *
     * @param sourceTable 来源表结构
     * @param diffs 差异列表
     */
    private void appendMissingIndexes(LogicalTable sourceTable, String targetTableName, List<SchemaDiff> diffs) {
        for (LogicalIndex sourceIndex : sourceTable.getIndexes().values()) {
            if (sourceIndex.isPrimaryKey()) {
                continue;
            }
            if (CollectionUtils.isEmpty(sourceIndex.getColumns())) {
                diffs.add(SchemaDiff.unsafe(SchemaDiffType.MISSING_INDEX, targetTableName,
                        "索引字段为空，跳过索引补齐：" + sourceIndex.getName()));
                continue;
            }
            // 缺表补齐后仍需补齐现场普通/唯一索引，避免建表成功但查询/约束结构不完整。
            diffs.add(SchemaDiff.missingIndex(targetTableName, sourceIndex));
        }
    }

    /**
     * 比较字段结构。
     *
     * @param sourceTable 来源表结构
     * @param targetTable 目标表结构
     * @param diffs 差异列表
     */
    private void compareColumns(LogicalTable sourceTable, LogicalTable targetTable, List<SchemaDiff> diffs) {
        String targetTableName = targetTable.getPhysicalName();
        for (Map.Entry<String, LogicalColumn> entry : sourceTable.getColumns().entrySet()) {
            LogicalColumn sourceColumn = entry.getValue();
            LogicalColumn targetColumn = targetTable.getColumn(sourceColumn.getName());
            if (Objects.isNull(targetColumn)) {
                if (sourceColumn.isPrimaryKey()) {
                    diffs.add(SchemaDiff.blocking(SchemaDiffType.UNSUPPORTED_CHANGE, targetTableName,
                            "不自动补齐已存在表的主键字段：" + sourceColumn.getName()));
                    continue;
                }
                if (!sourceColumn.isNullable() && !StringUtils.hasText(sourceColumn.getDefaultValue())) {
                    diffs.add(SchemaDiff.blocking(SchemaDiffType.UNSUPPORTED_CHANGE, targetTableName,
                            "不自动补齐无默认值的非空字段：" + sourceColumn.getName()));
                    continue;
                }
                diffs.add(SchemaDiff.missingColumn(targetTableName, sourceColumn));
                continue;
            }
            if (!isCompatibleType(sourceColumn.getLogicalType(), targetColumn.getLogicalType())) {
                diffs.add(SchemaDiff.blocking(SchemaDiffType.INCOMPATIBLE_COLUMN_TYPE, targetTableName,
                        "字段类型不兼容：" + sourceColumn.getName()));
                continue;
            }
            if (isTargetCapacitySmaller(sourceColumn, targetColumn)) {
                diffs.add(SchemaDiff.blocking(SchemaDiffType.COLUMN_CAPACITY_SMALLER, targetTableName,
                        "目标库字段容量小于源库字段：" + targetTableName + "." + sourceColumn.getName()
                                + "，source=" + capacity(sourceColumn)
                                + "，target=" + capacity(targetColumn)));
            }
            if (sourceColumn.isNullable() && !targetColumn.isNullable()) {
                // 目标库约束更严格会导致源库可为空数据写入失败，必须阻断。
                diffs.add(SchemaDiff.blocking(SchemaDiffType.COLUMN_NULLABILITY_CONFLICT, targetTableName,
                        "目标库字段空值约束严于源库字段：" + sourceColumn.getName()));
            }
        }
    }

    /**
     * 比较目标库额外字段。
     *
     * @param sourceTable 来源表结构
     * @param targetTable 目标表结构
     * @param diffs 差异列表
     */
    private void compareTargetExtraColumns(LogicalTable sourceTable, LogicalTable targetTable, List<SchemaDiff> diffs) {
        for (LogicalColumn targetColumn : targetTable.getColumns().values()) {
            if (sourceTable.hasColumn(targetColumn.getName())) {
                continue;
            }
            if (!targetColumn.isNullable() && !StringUtils.hasText(targetColumn.getDefaultValue())) {
                // 转储写入通常只包含源库字段，目标库额外必填字段会导致 insert 失败，必须阻断。
                diffs.add(SchemaDiff.blocking(SchemaDiffType.UNSUPPORTED_CHANGE, targetTable.getName(),
                        "目标库存在源库没有的额外无默认值非空字段：" + targetColumn.getName()));
                continue;
            }
            diffs.add(SchemaDiff.unsafe(SchemaDiffType.UNSUPPORTED_CHANGE, targetTable.getName(),
                    "目标库存在源库没有的额外字段，自动补齐跳过：" + targetColumn.getName()));
        }
    }

    /**
     * 比较索引结构。
     *
     * @param sourceTable 来源表结构
     * @param targetTable 目标表结构
     * @param diffs 差异列表
     */
    private void compareIndexes(LogicalTable sourceTable, LogicalTable targetTable, List<SchemaDiff> diffs) {
        String targetTableName = targetTable.getPhysicalName();
        for (LogicalIndex sourceIndex : sourceTable.getIndexes().values()) {
            if (sourceIndex.isPrimaryKey()) {
                continue;
            }
            if (targetTable.hasEquivalentIndex(sourceIndex)) {
                continue;
            }
            if (CollectionUtils.isEmpty(sourceIndex.getColumns())) {
                diffs.add(SchemaDiff.unsafe(SchemaDiffType.MISSING_INDEX, targetTableName,
                        "索引字段为空，跳过索引补齐：" + sourceIndex.getName()));
                continue;
            }
            diffs.add(SchemaDiff.missingIndex(targetTableName, sourceIndex));
        }
    }

    /**
     * 比较目标库额外唯一索引。
     *
     * @param sourceTable 来源表结构
     * @param targetTable 目标表结构
     * @param diffs 差异列表
     */
    private void compareTargetExtraIndexes(LogicalTable sourceTable, LogicalTable targetTable, List<SchemaDiff> diffs) {
        for (LogicalIndex targetIndex : targetTable.getIndexes().values()) {
            if (!targetIndex.isUnique() || targetIndex.isPrimaryKey() || sourceTable.hasEquivalentIndex(targetIndex)) {
                continue;
            }
            // 额外唯一约束可能拒绝源库合法重复数据，补齐流程不能视为成功。
            diffs.add(SchemaDiff.blocking(SchemaDiffType.UNSUPPORTED_CHANGE, targetTable.getName(),
                    "目标库存在源库没有的额外唯一索引：" + targetIndex.getName()));
        }
    }

    /**
     * 判断两个 JDBC 类型是否可视为同类。
     *
     * @param sourceType 来源字段 JDBC 类型
     * @param targetType 目标字段 JDBC 类型
     * @return true 表示类型兼容
     */
    private boolean isCompatibleType(int sourceType, int targetType) {
        if (sourceType == targetType) {
            return true;
        }
        if (isTextType(sourceType) && isTextType(targetType)) {
            return true;
        }
        if (isNumberType(sourceType) && isNumberType(targetType)) {
            return true;
        }
        if (isDateTimeType(sourceType) && isDateTimeType(targetType)) {
            return true;
        }
        return isBinaryType(sourceType) && isBinaryType(targetType);
    }

    /**
     * 判断是否文本类型。
     *
     * @param type JDBC 类型
     * @return true 表示文本类型
     */
    private boolean isTextType(int type) {
        return type == Types.CHAR || type == Types.VARCHAR || type == Types.LONGVARCHAR
                || type == Types.NCHAR || type == Types.NVARCHAR || type == Types.LONGNVARCHAR
                || type == Types.CLOB || type == Types.NCLOB;
    }

    /**
     * 判断是否数值类型。
     *
     * @param type JDBC 类型
     * @return true 表示数值类型
     */
    private boolean isNumberType(int type) {
        return type == Types.BIT || type == Types.TINYINT || type == Types.SMALLINT || type == Types.INTEGER
                || type == Types.BIGINT || type == Types.FLOAT || type == Types.REAL || type == Types.DOUBLE
                || type == Types.NUMERIC || type == Types.DECIMAL;
    }

    /**
     * 判断是否日期时间类型。
     *
     * @param type JDBC 类型
     * @return true 表示日期时间类型
     */
    private boolean isDateTimeType(int type) {
        return type == Types.DATE || type == Types.TIME || type == Types.TIMESTAMP
                || type == -101 || type == -102;
    }

    /**
     * 判断是否二进制类型。
     *
     * @param type JDBC 类型
     * @return true 表示二进制类型
     */
    private boolean isBinaryType(int type) {
        return type == Types.BINARY || type == Types.VARBINARY || type == Types.LONGVARBINARY
                || type == Types.BLOB;
    }

    /**
     * 判断目标字段容量是否小于来源字段。
     *
     * @param sourceColumn 来源字段
     * @param targetColumn 目标字段
     * @return true 表示目标容量更小
     */
    private boolean isTargetCapacitySmaller(LogicalColumn sourceColumn, LogicalColumn targetColumn) {
        if (isLargeObjectTextType(targetColumn.getLogicalType())) {
            return false;
        }
        if (isOracleIntegerToNativeInteger(sourceColumn, targetColumn)) {
            return false;
        }
        if (isTextType(sourceColumn.getLogicalType())) {
            return positive(sourceColumn.getLength()) && positive(targetColumn.getLength())
                    && targetColumn.getLength() < sourceColumn.getLength();
        }
        if (isNumberType(sourceColumn.getLogicalType())) {
            return positive(sourceColumn.getPrecision()) && positive(targetColumn.getPrecision())
                    && targetColumn.getPrecision() < sourceColumn.getPrecision();
        }
        return false;
    }

    /** Oracle INTEGER的JDBC NUMBER(38,0)与其他数据库原生整数类型按业务整数语义兼容。 */
    private boolean isOracleIntegerToNativeInteger(LogicalColumn sourceColumn,
            LogicalColumn targetColumn) {
        return (sourceColumn.getLogicalType() == Types.NUMERIC
                    || sourceColumn.getLogicalType() == Types.DECIMAL)
                && "NUMBER".equalsIgnoreCase(sourceColumn.getOriginalTypeName())
                && Integer.valueOf(38).equals(sourceColumn.getPrecision())
                && Integer.valueOf(0).equals(sourceColumn.getScale())
                && isNativeIntegerType(targetColumn.getLogicalType())
                && positive(targetColumn.getPrecision())
                && Integer.valueOf(0).equals(targetColumn.getScale());
    }

    /** 判断目标是否使用具备明确位宽的原生整数类型。 */
    private boolean isNativeIntegerType(int type) {
        return type == Types.TINYINT || type == Types.SMALLINT
                || type == Types.INTEGER || type == Types.BIGINT;
    }

    /** 生成不包含数据值的字段容量诊断。 */
    private String capacity(LogicalColumn column) {
        return column.getOriginalTypeName() + "(" + column.getPrecision()
                + "," + column.getScale() + ")";
    }

    /**
     * CLOB/NCLOB 的 JDBC COLUMN_SIZE 是驱动展示值，不代表大对象真实容量上限。
     */
    private boolean isLargeObjectTextType(int type) {
        return type == Types.CLOB || type == Types.NCLOB;
    }

    /**
     * 判断数值是否为正。
     *
     * @param value 数值
     * @return true 表示正数
     */
    private boolean positive(Integer value) {
        return Objects.nonNull(value) && value > 0;
    }
}
