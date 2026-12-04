package io.kkcoca.transfer.database.connection;

import java.util.Objects;

/** 源库和目标库组成的数据库连接配置。 */
public final class DatabaseConfiguration {

    /** 业务数据读取和清理使用的源库连接配置。 */
    private final DatabaseConnectionConfiguration source;

    /** 历史数据写入和查询使用的目标库连接配置。 */
    private final DatabaseConnectionConfiguration target;

    /**
     * 创建完整数据库连接配置。
     *
     * @param source 源库连接配置
     * @param target 目标库连接配置
     */
    public DatabaseConfiguration(DatabaseConnectionConfiguration source,
            DatabaseConnectionConfiguration target) {
        this.source = source;
        this.target = target;
    }

    /**
     * 获取源库连接配置。
     *
     * @return 源库连接配置
     */
    public DatabaseConnectionConfiguration getSource() {
        return source;
    }

    /**
     * 获取目标库连接配置。
     *
     * @return 目标库连接配置
     */
    public DatabaseConnectionConfiguration getTarget() {
        return target;
    }

    /**
     * 判断源库和目标库是否都已配置。
     *
     * @return true 表示两侧连接配置完整
     */
    public boolean isConfigured() {
        return Objects.nonNull(source) && source.isConfigured()
                && Objects.nonNull(target) && target.isConfigured();
    }

    /**
     * 计算不包含敏感信息的数据库环境身份。
     *
     * @return 数据库环境身份
     */
    public DatabaseEnvironmentIdentity identity() {
        return new DatabaseEnvironmentIdentity(DatabaseIdentity.from(source), DatabaseIdentity.from(target));
    }

}
