package io.kkcoca.transfer.database.bootstrap.supplement.model;

/**
 * 归一化后的字段结构，保留 DDL 补齐需要的类型、长度和约束信息。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class LogicalColumn {

    /** 字段名。 */
    private final String name;

    /** JDBC 逻辑类型。 */
    private final int logicalType;

    /** 原始数据库类型名。 */
    private final String originalTypeName;

    /** 字段长度。 */
    private final Integer length;

    /** 数值精度。 */
    private final Integer precision;

    /** 数值小数位。 */
    private final Integer scale;

    /** 是否允许为空。 */
    private final boolean nullable;

    /** 默认值表达式。 */
    private final String defaultValue;

    /** 是否主键字段。 */
    private final boolean primaryKey;

    /** 字段顺序。 */
    private final int ordinalPosition;

    /**
     * 创建逻辑字段结构。
     *
     * @param name 字段名
     * @param logicalType JDBC 逻辑类型
     * @param originalTypeName 原始数据库类型名
     * @param length 字段长度
     * @param precision 数值精度
     * @param scale 数值小数位
     * @param nullable 是否允许为空
     * @param defaultValue 默认值表达式
     * @param primaryKey 是否主键字段
     * @param ordinalPosition 字段顺序
     */
    public LogicalColumn(String name, int logicalType, String originalTypeName, Integer length, Integer precision,
            Integer scale, boolean nullable, String defaultValue, boolean primaryKey, int ordinalPosition) {
        this.name = name;
        this.logicalType = logicalType;
        this.originalTypeName = originalTypeName;
        this.length = length;
        this.precision = precision;
        this.scale = scale;
        this.nullable = nullable;
        this.defaultValue = defaultValue;
        this.primaryKey = primaryKey;
        this.ordinalPosition = ordinalPosition;
    }

    /**
     * 获取字段名。
     *
     * @return 字段名
     */
    public String getName() {
        return name;
    }

    /**
     * 获取 JDBC 逻辑类型。
     *
     * @return JDBC 逻辑类型
     */
    public int getLogicalType() {
        return logicalType;
    }

    /**
     * 获取原始数据库类型名。
     *
     * @return 原始数据库类型名
     */
    public String getOriginalTypeName() {
        return originalTypeName;
    }

    /**
     * 获取字段长度。
     *
     * @return 字段长度
     */
    public Integer getLength() {
        return length;
    }

    /**
     * 获取数值精度。
     *
     * @return 数值精度
     */
    public Integer getPrecision() {
        return precision;
    }

    /**
     * 获取数值小数位。
     *
     * @return 数值小数位
     */
    public Integer getScale() {
        return scale;
    }

    /**
     * 判断字段是否允许为空。
     *
     * @return true 表示允许为空
     */
    public boolean isNullable() {
        return nullable;
    }

    /**
     * 获取默认值表达式。
     *
     * @return 默认值表达式
     */
    public String getDefaultValue() {
        return defaultValue;
    }

    /**
     * 判断字段是否主键字段。
     *
     * @return true 表示主键字段
     */
    public boolean isPrimaryKey() {
        return primaryKey;
    }

    /**
     * 获取字段顺序。
     *
     * @return 字段顺序
     */
    public int getOrdinalPosition() {
        return ordinalPosition;
    }
}
