package io.kkcoca.transfer.database.connection;

/** 数据库连接创建、验证或切换失败。 */
public class DatabaseConnectionException extends RuntimeException {

    /**
     * 创建数据库连接异常。
     *
     * @param message 面向调用方的失败说明
     * @param cause 原始连接或验证异常
     */
    public DatabaseConnectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
