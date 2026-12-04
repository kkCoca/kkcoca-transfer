package io.kkcoca.transfer.database.bootstrap.supplement.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 归一化后的单表结构，保存字段、索引和主键信息。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class LogicalTable {

    /** 跨源库和目标库比较使用的业务逻辑表名。 */
    private final String logicalName;

    /** 当前数据源元数据返回的真实物理表名。 */
    private final String physicalName;

    /** 字段名到字段结构的映射，key 统一使用大写名称。 */
    private final Map<String, LogicalColumn> columns = new LinkedHashMap<String, LogicalColumn>();

    /** 索引签名到索引结构的映射，key 统一使用归一化签名。 */
    private final Map<String, LogicalIndex> indexes = new LinkedHashMap<String, LogicalIndex>();

    /** 主键字段列表，按数据库元数据顺序保存。 */
    private final List<String> primaryKeyColumns = new ArrayList<String>();

    /**
     * 创建逻辑表结构。
     *
     * @param name 表名
     */
    public LogicalTable(String name) {
        this(name, name);
    }

    /**
     * 创建逻辑表结构并分别保存逻辑名称和当前数据库物理名称。
     *
     * @param logicalName 业务逻辑表名
     * @param physicalName 当前数据库真实物理表名
     */
    public LogicalTable(String logicalName, String physicalName) {
        this.logicalName = logicalName;
        this.physicalName = physicalName;
    }

    /**
     * 获取当前数据库真实物理表名。
     *
     * @return 物理表名
     */
    public String getName() {
        return physicalName;
    }

    /**
     * 获取跨源库和目标库比较使用的业务逻辑表名。
     *
     * @return 逻辑表名
     */
    public String getLogicalName() {
        return logicalName;
    }

    /**
     * 获取当前数据源元数据返回的真实物理表名。
     *
     * @return 物理表名
     */
    public String getPhysicalName() {
        return physicalName;
    }

    /**
     * 添加字段结构。
     *
     * @param column 字段结构
     */
    public void addColumn(LogicalColumn column) {
        if (Objects.isNull(column)) {
            return;
        }
        columns.put(LogicalSchema.normalizeIdentifier(column.getName()), column);
    }

    /**
     * 判断字段是否存在。
     *
     * @param columnName 字段名
     * @return true 表示存在
     */
    public boolean hasColumn(String columnName) {
        return columns.containsKey(LogicalSchema.normalizeIdentifier(columnName));
    }

    /**
     * 获取字段结构。
     *
     * @param columnName 字段名
     * @return 字段结构，不存在时返回 null
     */
    public LogicalColumn getColumn(String columnName) {
        return columns.get(LogicalSchema.normalizeIdentifier(columnName));
    }

    /**
     * 获取全部字段结构。
     *
     * @return 只读字段映射
     */
    public Map<String, LogicalColumn> getColumns() {
        return Collections.unmodifiableMap(columns);
    }

    /**
     * 添加索引结构。
     *
     * @param index 索引结构
     */
    public void addIndex(LogicalIndex index) {
        if (Objects.isNull(index)) {
            return;
        }
        indexes.put(index.getSignature(), index);
    }

    /**
     * 判断索引是否存在。
     *
     * @param index 索引结构
     * @return true 表示存在同等索引
     */
    public boolean hasEquivalentIndex(LogicalIndex index) {
        return Objects.nonNull(index) && indexes.containsKey(index.getSignature());
    }

    /**
     * 获取全部索引结构。
     *
     * @return 只读索引映射
     */
    public Map<String, LogicalIndex> getIndexes() {
        return Collections.unmodifiableMap(indexes);
    }

    /**
     * 添加主键字段。
     *
     * @param columnName 字段名
     */
    public void addPrimaryKeyColumn(String columnName) {
        String normalized = LogicalSchema.normalizeIdentifier(columnName);
        if (!normalized.isEmpty() && !primaryKeyColumns.contains(normalized)) {
            // 主键顺序会影响建表语句，因此按 metadata 返回顺序保留。
            primaryKeyColumns.add(normalized);
        }
    }

    /**
     * 获取主键字段列表。
     *
     * @return 只读主键字段列表
     */
    public List<String> getPrimaryKeyColumns() {
        return Collections.unmodifiableList(primaryKeyColumns);
    }
}
