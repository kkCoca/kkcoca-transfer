package io.kkcoca.transfer.database;

/** 源库控制表初始化失败，调用方应按数据库访问错误处理。 */
public final class DatabaseControlInitializationException extends RuntimeException {

    /**
     * 创建源库控制表初始化异常。
     *
     * @param message 面向调用方的失败说明
     * @param cause 原始初始化异常
     */
    public DatabaseControlInitializationException(String message, Throwable cause) {
        super(message, cause);
    }
}
