package io.kkcoca.transfer.database.connection;

/** 单个数据库端点的不可变连接配置。 */
public final class DatabaseConnectionConfiguration {

    /** 创建数据库连接时使用的登录用户。 */
    private final String username;

    /** 仅供连接工厂使用、不得进入身份事件和日志的登录凭证。 */
    private final String password;

    /** 当前数据库端点要求加载的 JDBC 驱动实现。 */
    private final String driverClassName;

    /** 标识数据库类型和网络端点的 JDBC 连接地址。 */
    private final String jdbcUrl;

    /** 当前端点允许建立的最大连接数，未配置时由连接池采用默认值。 */
    private final Integer maximumPoolSize;

    /** 当前端点保持的最小空闲连接数，未配置时由连接池采用默认值。 */
    private final Integer minimumIdle;

    /** 从连接池获取连接的最长等待毫秒数，未配置时采用默认值。 */
    private final Long connectionTimeout;

    /**
     * 创建单个数据库端点连接配置。
     *
     * @param username 数据库用户名
     * @param password 数据库密码
     * @param driverClassName JDBC 驱动类名
     * @param jdbcUrl JDBC 连接地址
     * @param maximumPoolSize 最大连接池大小
     * @param minimumIdle 最小空闲连接数
     * @param connectionTimeout 获取连接超时毫秒数
     */
    public DatabaseConnectionConfiguration(String username, String password, String driverClassName,
            String jdbcUrl, Integer maximumPoolSize, Integer minimumIdle, Long connectionTimeout) {
        this.username = username;
        this.password = password;
        this.driverClassName = driverClassName;
        this.jdbcUrl = jdbcUrl;
        this.maximumPoolSize = maximumPoolSize;
        this.minimumIdle = minimumIdle;
        this.connectionTimeout = connectionTimeout;
    }

    /** @return 数据库用户名 */
    public String getUsername() {
        return username;
    }

    /** @return 数据库密码 */
    public String getPassword() {
        return password;
    }

    /** @return JDBC 驱动类名 */
    public String getDriverClassName() {
        return driverClassName;
    }

    /** @return JDBC 连接地址 */
    public String getJdbcUrl() {
        return jdbcUrl;
    }

    /** @return 最大连接池大小 */
    public Integer getMaximumPoolSize() {
        return maximumPoolSize;
    }

    /** @return 最小空闲连接数 */
    public Integer getMinimumIdle() {
        return minimumIdle;
    }

    /** @return 获取连接超时毫秒数 */
    public Long getConnectionTimeout() {
        return connectionTimeout;
    }

    /**
     * 判断当前端点是否配置了有效 JDBC URL。
     *
     * @return true 表示端点已经配置
     */
    public boolean isConfigured() {
        return jdbcUrl != null && !jdbcUrl.trim().isEmpty();
    }
}
