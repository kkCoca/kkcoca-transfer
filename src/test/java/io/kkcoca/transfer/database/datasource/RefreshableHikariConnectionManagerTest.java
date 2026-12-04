package io.kkcoca.transfer.database.datasource;

import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseConnectionConfiguration;
import org.junit.Assert;
import org.junit.Test;

/** Refreshable Hikari connection ownership contract tests. */
public class RefreshableHikariConnectionManagerTest {

    @Test
    public void activateShouldRejectIncompleteConfiguration() {
        RefreshableHikariConnectionManager manager = new RefreshableHikariConnectionManager(
                new RefreshableDataSource("sourceDataSource"),
                new RefreshableDataSource("targetDataSource"));

        assertIncompleteConfigurationRejected(manager, new DatabaseConfiguration(null, configuration()));
        assertIncompleteConfigurationRejected(manager, new DatabaseConfiguration(configuration(), null));
    }

    private void assertIncompleteConfigurationRejected(RefreshableHikariConnectionManager manager,
            DatabaseConfiguration configuration) {
        try {
            manager.activate(configuration);
            Assert.fail("源库或目标库配置缺失时应拒绝激活");
        } catch (IllegalArgumentException expected) {
            Assert.assertEquals("源库和目标库配置不能为空", expected.getMessage());
        }
    }

    private DatabaseConnectionConfiguration configuration() {
        return new DatabaseConnectionConfiguration("user", "password", "driver", "jdbc:test",
                null, null, null);
    }
}
