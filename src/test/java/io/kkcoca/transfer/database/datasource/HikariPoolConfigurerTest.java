package io.kkcoca.transfer.database.datasource;

import com.zaxxer.hikari.HikariConfig;
import io.kkcoca.transfer.database.connection.DatabaseConnectionConfiguration;
import org.junit.Assert;
import org.junit.Test;

/** Hikari 连接池配置器测试。 */
public class HikariPoolConfigurerTest {

    @Test
    public void applyShouldUseRoleDefaultsWhenPropertiesMissing() {
        HikariConfig hikariConfig = new HikariConfig();

        HikariPoolConfigurer.apply(hikariConfig, configuration(null, null, null),
                HikariPoolConfigurer.SOURCE_MAXIMUM_POOL_SIZE, HikariPoolConfigurer.SOURCE_MINIMUM_IDLE);

        Assert.assertEquals(20, hikariConfig.getMaximumPoolSize());
        Assert.assertEquals(4, hikariConfig.getMinimumIdle());
        Assert.assertEquals(30000L, hikariConfig.getConnectionTimeout());
    }

    @Test
    public void applyShouldPreferExplicitProperties() {
        HikariConfig hikariConfig = new HikariConfig();

        HikariPoolConfigurer.apply(hikariConfig, configuration(16, 3, 45000L),
                HikariPoolConfigurer.TARGET_MAXIMUM_POOL_SIZE, HikariPoolConfigurer.TARGET_MINIMUM_IDLE);

        Assert.assertEquals(16, hikariConfig.getMaximumPoolSize());
        Assert.assertEquals(3, hikariConfig.getMinimumIdle());
        Assert.assertEquals(45000L, hikariConfig.getConnectionTimeout());
    }

    private DatabaseConnectionConfiguration configuration(Integer maximumPoolSize,
            Integer minimumIdle, Long connectionTimeout) {
        return new DatabaseConnectionConfiguration(null, null, null, "jdbc:sqlite::memory:",
                maximumPoolSize, minimumIdle, connectionTimeout);
    }
}
