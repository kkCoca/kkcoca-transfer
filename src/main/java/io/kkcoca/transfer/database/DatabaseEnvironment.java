package io.kkcoca.transfer.database;

import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseEnvironmentIdentity;

import java.util.Objects;

/** 可捕获并在配置失败时恢复的完整数据库运行环境。 */
public final class DatabaseEnvironment {

    /** 可用于重新激活或失败回滚的完整数据库连接配置。 */
    private final DatabaseConfiguration configuration;

    /** 不包含密码等敏感信息、用于识别数据库切换的环境身份。 */
    private final DatabaseEnvironmentIdentity identity;

    /** 与当前连接配置对应的数据库准备和可用状态。 */
    private final DatabaseStatus status;

    /**
     * 创建可恢复的数据库运行环境。
     *
     * @param configuration 源库与目标库连接配置
     * @param status 当前数据库就绪状态
     */
    public DatabaseEnvironment(DatabaseConfiguration configuration, DatabaseStatus status) {
        this.configuration = Objects.requireNonNull(configuration, "数据库配置不能为空");
        this.identity = configuration.identity();
        this.status = Objects.requireNonNull(status, "数据库状态不能为空");
    }

    /**
     * 获取当前环境使用的数据库配置。
     *
     * @return 数据库配置
     */
    public DatabaseConfiguration getConfiguration() {
        return configuration;
    }

    /**
     * 获取不包含敏感连接信息的环境身份。
     *
     * @return 数据库环境身份
     */
    public DatabaseEnvironmentIdentity getIdentity() {
        return identity;
    }

    /**
     * 获取当前环境的就绪状态。
     *
     * @return 数据库状态
     */
    public DatabaseStatus getStatus() {
        return status;
    }
}
