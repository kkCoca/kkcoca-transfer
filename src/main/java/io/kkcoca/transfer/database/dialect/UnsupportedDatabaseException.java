package io.kkcoca.transfer.database.dialect;

/**
 * 不支持的数据库类型异常。
 *
 * @author AI.Coding
 * @date 2026-06-11
 */
public class UnsupportedDatabaseException extends RuntimeException {

    public UnsupportedDatabaseException(String message) {
        super(message);
    }

    public UnsupportedDatabaseException(String message, Throwable cause) {
        super(message, cause);
    }
}
