package io.kkcoca.transfer.database.bootstrap.supplement.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 归一化后的索引结构，通过唯一性和字段顺序生成等价签名。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class LogicalIndex {

    /** 索引名。 */
    private final String name;

    /** 是否唯一索引。 */
    private final boolean unique;

    /** 索引字段列表。 */
    private final List<String> columns;

    /** 是否主键索引。 */
    private final boolean primaryKey;

    /** 是否为外键约束支撑索引。 */
    private final boolean foreignKeySupporting;

    /**
     * 创建逻辑索引结构。
     *
     * @param name 索引名
     * @param unique 是否唯一索引
     * @param columns 索引字段列表
     * @param primaryKey 是否主键索引
     */
    public LogicalIndex(String name, boolean unique, List<String> columns, boolean primaryKey) {
        this(name, unique, columns, primaryKey, false);
    }

    /**
     * 创建逻辑索引结构。
     *
     * @param name 索引名
     * @param unique 是否唯一索引
     * @param columns 索引字段列表
     * @param primaryKey 是否主键索引
     * @param foreignKeySupporting 是否为外键约束支撑索引
     */
    public LogicalIndex(String name, boolean unique, List<String> columns, boolean primaryKey, boolean foreignKeySupporting) {
        this.name = name;
        this.unique = unique;
        this.columns = normalizeColumns(columns);
        this.primaryKey = primaryKey;
        this.foreignKeySupporting = foreignKeySupporting;
    }

    /**
     * 获取索引名。
     *
     * @return 索引名
     */
    public String getName() {
        return name;
    }

    /**
     * 判断是否唯一索引。
     *
     * @return true 表示唯一索引
     */
    public boolean isUnique() {
        return unique;
    }

    /**
     * 获取索引字段列表。
     *
     * @return 只读索引字段列表
     */
    public List<String> getColumns() {
        return Collections.unmodifiableList(columns);
    }

    /**
     * 判断是否主键索引。
     *
     * @return true 表示主键索引
     */
    public boolean isPrimaryKey() {
        return primaryKey;
    }

    /**
     * 判断是否为外键约束支撑索引。
     *
     * @return true 表示索引字段前缀支撑外键约束
     */
    public boolean isForeignKeySupporting() {
        return foreignKeySupporting;
    }

    /**
     * 获取索引等价签名。
     *
     * @return 索引等价签名
     */
    public String getSignature() {
        return (unique ? "U:" : "N:") + String.join(",", columns);
    }

    /**
     * 归一化索引字段列表。
     *
     * @param sourceColumns 原始字段列表
     * @return 归一化字段列表
     */
    private List<String> normalizeColumns(List<String> sourceColumns) {
        List<String> normalized = new ArrayList<String>();
        if (java.util.Objects.isNull(sourceColumns)) {
            return normalized;
        }
        for (String column : sourceColumns) {
            String normalizedColumn = LogicalSchema.normalizeIdentifier(column);
            if (!normalizedColumn.isEmpty()) {
                // 索引字段顺序参与等价判断，不能排序后比较。
                normalized.add(normalizedColumn);
            }
        }
        return normalized;
    }
}