package io.kkcoca.transfer.stage.sync.transaction;

import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;

/**
 * 同步事务执行器测试。
 *
 * @author by AI.Coding
 * @date 2026-05-26
 */
public class SyncTransactionExecutorTest {

    /**
     * 源库和目标库写入应在异常时一起回滚。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void executeShouldRollbackSourceAndTargetWhenCallbackFails() throws Exception {
        DataSource sourceDataSource = createDataSource();
        DataSource targetDataSource = createDataSource();
        createTable(sourceDataSource, "SOURCE_ITEM");
        createTable(targetDataSource, "TARGET_ITEM");
        SyncTransactionExecutor executor = new SyncTransactionExecutor(
                new DataSourceTransactionManager(sourceDataSource), new DataSourceTransactionManager(targetDataSource));
        final JdbcTemplate sourceJdbcTemplate = new JdbcTemplate(sourceDataSource);
        final JdbcTemplate targetJdbcTemplate = new JdbcTemplate(targetDataSource);

        try {
            executor.execute(new Runnable() {
                /**
                 * 执行事务内写入并模拟后续失败。
                 */
                @Override
                public void run() {
                    sourceJdbcTemplate.update("insert into SOURCE_ITEM(ID) values(1)");
                    targetJdbcTemplate.update("insert into TARGET_ITEM(ID) values(1)");
                    throw new IllegalStateException("后续同步失败");
                }
            });
            Assert.fail("同步失败应抛出异常");
        } catch (IllegalStateException e) {
            Assert.assertEquals("后续同步失败", e.getMessage());
        }

        Assert.assertEquals(Integer.valueOf(0), sourceJdbcTemplate.queryForObject("select count(1) from SOURCE_ITEM", Integer.class));
        Assert.assertEquals(Integer.valueOf(0), targetJdbcTemplate.queryForObject("select count(1) from TARGET_ITEM", Integer.class));
    }

    /**
     * 创建测试数据源。
     *
     * @return 测试数据源
     */
    private DataSource createDataSource() {
        return new DriverManagerDataSource("jdbc:sqlite:target/" + UUID.randomUUID().toString() + ".db");
    }

    /**
     * 创建测试表。
     *
     * @param dataSource 测试数据源
     * @param tableName 表名
     * @throws Exception 测试数据库异常
     */
    private void createTable(DataSource dataSource, String tableName) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("create table " + tableName + "(ID integer primary key)");
        }
    }
}
