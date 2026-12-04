package io.kkcoca.transfer.database.connection;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/**
 * 使用应用已经创建并拥有的外部双数据源连接管理器。
 * <p>
 * 适用于通过 Spring Bean 提供源库和目标库的嵌入式场景；数据源创建、切换和关闭由应用负责。
 * 需要运行期切换连接时，应用可以提供其他 {@link DatabaseConnectionManager} 实现。
 */
public final class ExternalDataSourceConnectionManager implements DatabaseConnectionManager {

    private final DataSource sourceDataSource;
    private final DataSource targetDataSource;

    public ExternalDataSourceConnectionManager(DataSource sourceDataSource, DataSource targetDataSource) {
        this.sourceDataSource = Objects.requireNonNull(sourceDataSource, "源库数据源不能为空");
        this.targetDataSource = Objects.requireNonNull(targetDataSource, "目标库数据源不能为空");
    }

    @Override
    public void activate(DatabaseConfiguration configuration) {
        if (Objects.nonNull(configuration) && !configuration.isConfigured()) {
            throw new IllegalArgumentException("数据库配置不完整");
        }
        if (!isAvailable()) {
            throw new IllegalStateException("源库或目标库连接不可用");
        }
    }

    @Override
    public void clear() {
        // 外部数据源由 Spring 容器及应用负责生命周期，框架不得主动关闭。
    }

    @Override
    public boolean isAvailable() {
        return canConnect(sourceDataSource) && canConnect(targetDataSource);
    }

    private boolean canConnect(DataSource dataSource) {
        try (Connection ignored = dataSource.getConnection()) {
            return true;
        } catch (SQLException e) {
            return false;
        }
    }
}
