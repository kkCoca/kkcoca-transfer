package io.kkcoca.transfer.database.bootstrap.supplement.model;

/**
 * 结构差异类型枚举，限定结构补齐允许识别和处理的差异范围。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public enum SchemaDiffType {
    /** 目标库缺少整张业务表。 */
    MISSING_TABLE,
    /** 目标库缺少字段。 */
    MISSING_COLUMN,
    /** 目标库缺少普通或唯一索引。 */
    MISSING_INDEX,
    /** 同名字段类型不兼容。 */
    INCOMPATIBLE_COLUMN_TYPE,
    /** 同名字段容量小于源库字段。 */
    COLUMN_CAPACITY_SMALLER,
    /** 同名字段空值约束不兼容。 */
    COLUMN_NULLABILITY_CONFLICT,
    /** 不在自动补齐白名单内的差异。 */
    UNSUPPORTED_CHANGE
}
