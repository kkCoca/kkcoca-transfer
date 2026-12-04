package io.kkcoca.transfer.definition;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 数据转储记录基类，提供列值承载和转储引擎可识别的统一主键访问能力。
 *
 * @author by AI.Coding
 * @date 2026-06-03
 */
public abstract class TransferRecord {

    /** 虚拟实体列值集合，key 使用数据库列名。 */
    private final Map<String, Object> values = new LinkedHashMap<String, Object>();

    /**
     * 按数据库列名读取列值。
     *
     * @param columnName 数据库列名
     * @return 列值
     */
    public Object get(String columnName) {
        return values.get(normalizeColumnName(columnName));
    }

    /**
     * 按数据库列名写入列值。
     *
     * @param columnName 数据库列名
     * @param value 列值
     */
    public void set(String columnName, Object value) {
        values.put(normalizeColumnName(columnName), value);
    }

    /**
     * 判断虚拟实体是否包含指定数据库列。
     *
     * @param columnName 数据库列名
     * @return true 表示包含该列
     */
    public boolean contains(String columnName) {
        return values.containsKey(normalizeColumnName(columnName));
    }

    /**
     * 获取实体主键。
     *
     * @return 实体主键
     */
    public Long getId() {
        return getLong("ID");
    }

    /**
     * 设置实体主键。
     *
     * @param id 实体主键
     */
    public void setId(Long id) {
        set("ID", id);
    }

    /**
     * 按数据库列名读取 Long 值。
     *
     * @param columnName 数据库列名
     * @return Long 值
     */
    protected Long getLong(String columnName) {
        Object value = get(columnName);
        if (value instanceof Long) {
            return (Long) value;
        }
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return null;
    }

    /**
     * 按数据库列名读取 String 值。
     *
     * @param columnName 数据库列名
     * @return String 值
     */
    protected String getString(String columnName) {
        Object value = get(columnName);
        return Objects.isNull(value) ? null : String.valueOf(value);
    }

    /**
     * 归一化数据库列名，保证虚拟实体内部 key 一致。
     *
     * @param columnName 数据库列名
     * @return 归一化后的数据库列名
     */
    private String normalizeColumnName(String columnName) {
        if (Objects.isNull(columnName)) {
            throw new IllegalArgumentException("列名不能为空");
        }
        return columnName.trim().toUpperCase();
    }
}
