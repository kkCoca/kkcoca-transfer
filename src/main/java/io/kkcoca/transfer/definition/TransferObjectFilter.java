package io.kkcoca.transfer.definition;

import org.springframework.util.StringUtils;

import java.util.Objects;

/**
 * 转储对象固定过滤条件，是注解元数据解析后的运行期不可变值对象。
 *
 * @author by AI.Coding
 * @date 2026-07-10
 */
public final class TransferObjectFilter {

    /** 过滤字段。 */
    private final String key;
    /** 过滤操作符。 */
    private final TransferFilterOperator operator;
    /** 过滤值；无值操作符为 null。 */
    private final String value;

    /**
     * 创建转储过滤条件。
     *
     * @param key 过滤字段
     * @param operator 过滤操作符
     * @param value 过滤值
     */
    private TransferObjectFilter(String key, TransferFilterOperator operator, String value) {
        validate(key, operator, value);
        this.key = key;
        this.operator = operator;
        this.value = requiresValue(operator) ? value : null;
    }

    /**
     * 创建转储过滤条件。
     *
     * @param key 过滤字段
     * @param operator 过滤操作符
     * @param value 过滤值
     * @return 转储过滤条件
     */
    public static TransferObjectFilter of(String key, TransferFilterOperator operator, String value) {
        return new TransferObjectFilter(key, operator, value);
    }

    /**
     * 创建非空过滤条件。
     *
     * @param key 过滤字段
     * @return 非空过滤条件
     */
    public static TransferObjectFilter isNotNull(String key) {
        return new TransferObjectFilter(key, TransferFilterOperator.IS_NOT_NULL, null);
    }

    /** 校验过滤条件结构。 */
    private static void validate(String key, TransferFilterOperator operator, String value) {
        if (!StringUtils.hasText(key)) {
            throw new IllegalArgumentException("转储过滤字段不能为空");
        }
        if (Objects.isNull(operator)) {
            throw new IllegalArgumentException("转储过滤操作符不能为空：" + key);
        }
        if (requiresValue(operator) && !StringUtils.hasText(value)) {
            throw new IllegalArgumentException("转储过滤值不能为空：" + key);
        }
        if (!requiresValue(operator) && StringUtils.hasText(value)) {
            throw new IllegalArgumentException("转储过滤操作符不允许配置值：" + key);
        }
    }

    /** 判断操作符是否需要值。 */
    private static boolean requiresValue(TransferFilterOperator operator) {
        return TransferFilterOperator.EQUAL.equals(operator) || TransferFilterOperator.NOT_EQUAL.equals(operator);
    }

    /** 获取过滤字段。 */
    public String getKey() { return key; }

    /** 获取过滤操作符。 */
    public TransferFilterOperator getOperator() { return operator; }

    /** 获取过滤值。 */
    public String getValue() { return value; }

    /** {@inheritDoc} */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof TransferObjectFilter)) {
            return false;
        }
        TransferObjectFilter that = (TransferObjectFilter) other;
        return Objects.equals(key, that.key)
                && Objects.equals(operator, that.operator)
                && Objects.equals(value, that.value);
    }

    /** {@inheritDoc} */
    @Override
    public int hashCode() {
        return Objects.hash(key, operator, value);
    }
}
