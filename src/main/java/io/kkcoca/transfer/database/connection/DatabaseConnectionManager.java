package io.kkcoca.transfer.database.connection;

/** 运行期源库和目标库连接管理入口。 */
public interface DatabaseConnectionManager {

    /**
     * 激活当前运行期源库和目标库连接。实现可以使用固定外部数据源，也可以创建并替换由框架管理的数据源。
     *
     * @param configuration 目标数据库配置
     */
    void activate(DatabaseConfiguration configuration);

    /** 清理当前运行期连接；外部拥有的数据源由其所有者负责关闭。 */
    void clear();

    /**
     * 判断两侧运行期连接是否都可用。
     *
     * @return true 表示源库和目标库连接均可用
     */
    boolean isAvailable();
}
