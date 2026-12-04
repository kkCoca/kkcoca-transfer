package io.kkcoca.transfer.database.bootstrap.supplement.model;

import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 归一化后的数据库结构集合，用于屏蔽不同数据库元数据大小写差异。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class LogicalSchema {

    /** 表名到表结构的映射，key 统一使用大写名称。 */
    private final Map<String, LogicalTable> tables = new LinkedHashMap<String, LogicalTable>();

    /**
     * 添加逻辑表结构。
     *
     * @param table 逻辑表结构
     */
    public void addTable(LogicalTable table) {
        if (Objects.isNull(table)) {
            return;
        }
        // Schema 的 key 只表达业务逻辑身份，物理名称保留在 LogicalTable 内供目标库 DDL 使用。
        tables.put(normalizeIdentifier(table.getLogicalName()), table);
    }

    /**
     * 获取逻辑表结构。
     *
     * @param tableName 表名
     * @return 逻辑表结构，不存在时返回 null
     */
    public LogicalTable getTable(String tableName) {
        return tables.get(normalizeIdentifier(tableName));
    }

    /**
     * 获取全部逻辑表结构。
     *
     * @return 只读表结构映射
     */
    public Map<String, LogicalTable> getTables() {
        return Collections.unmodifiableMap(tables);
    }

    /**
     * 归一化数据库对象标识符。
     *
     * @param identifier 原始标识符
     * @return 大写标识符，空值返回空字符串
     */
    public static String normalizeIdentifier(String identifier) {
        if (!StringUtils.hasText(identifier)) {
            return "";
        }
        return identifier.trim().toUpperCase(Locale.ENGLISH);
    }
}
