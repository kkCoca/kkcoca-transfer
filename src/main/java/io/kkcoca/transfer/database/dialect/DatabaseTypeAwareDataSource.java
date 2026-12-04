package io.kkcoca.transfer.database.dialect;

/**
 * 显式携带原始数据库类型的数据源契约。
 *
 * <p>适用于 JDBC 驱动为了兼容协议而改写 URL，且连接 metadata 无法反映真实产品身份的场景。</p>
 */
public interface DatabaseTypeAwareDataSource {

    /**
     * 获取创建数据源时由原始 JDBC URL 识别出的数据库类型。
     *
     * @return 原始数据库类型
     */
    DatabaseType getDatabaseType();
}
