package io.kkcoca.transfer.database.dialect;

/**
 * JDBC CLOB 字符串绑定模式。
 *
 * @author by AI.Coding
 * @date 2026-07-30
 */
public enum JdbcClobBindingMode {
    /** 使用字符流绑定，兼容 Oracle 等不接受 String 通用绑定的驱动。 */
    CHARACTER_STREAM,
    /** 使用带 JDBC 类型的 setObject 绑定，适用于流协议开销较高的驱动。 */
    TYPED_OBJECT
}