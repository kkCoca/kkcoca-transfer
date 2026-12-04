package io.kkcoca.transfer.database.datasource;


import org.junit.Assert;
import org.junit.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.logging.Logger;

/**
 * 可刷新数据源代理测试。
 *
 * @author by AI.Coding
 * @date 2026-06-16
 */
public class RefreshableDataSourceTest {

    /**
     * 空 target 时获取连接应抛出明确的 SQLException，避免出现空指针。
     *
     * @throws SQLException 获取连接失败时抛出
     */
    @Test
    public void getConnectionShouldFailWhenTargetAbsent() throws SQLException {
        RefreshableDataSource dataSource = new RefreshableDataSource("sourceDataSource");

        try {
            dataSource.getConnection();
            Assert.fail("空 target 应阻止获取连接");
        } catch (SQLException e) {
            Assert.assertTrue(e.getMessage().contains("sourceDataSource"));
        }
    }

    /**
     * 刷新 target 后，后续获取连接应委托给新的数据源。
     *
     * @throws SQLException 获取连接失败时抛出
     */
    @Test
    public void refreshShouldDelegateConnectionToNewTarget() throws SQLException {
        RefreshableDataSource dataSource = new RefreshableDataSource("sourceDataSource");
        CountingDataSource first = new CountingDataSource();
        CountingDataSource second = new CountingDataSource();

        Assert.assertNull(dataSource.refresh(first));
        Assert.assertSame(first, dataSource.getTargetDataSource());
        Assert.assertNotNull(dataSource.getConnection());
        Assert.assertEquals(1, first.getConnectionCount);

        Assert.assertSame(first, dataSource.refresh(second));
        Assert.assertSame(second, dataSource.getTargetDataSource());
        Assert.assertNotNull(dataSource.getConnection());
        Assert.assertEquals(1, second.getConnectionCount);
    }

    /**
     * 代理应支持对当前 target 的 unwrap 判断，便于框架识别底层实现。
     *
     * @throws SQLException 解包失败时抛出
     */
    @Test
    public void unwrapShouldReturnTargetWhenTypeMatches() throws SQLException {
        RefreshableDataSource dataSource = new RefreshableDataSource("sourceDataSource");
        CountingDataSource target = new CountingDataSource();

        dataSource.refresh(target);

        Assert.assertTrue(dataSource.isWrapperFor(CountingDataSource.class));
        Assert.assertSame(target, dataSource.unwrap(CountingDataSource.class));
    }

    /** 记录连接获取次数的测试数据源。 */
    private static class CountingDataSource implements DataSource {
        /** 获取连接次数。 */
        private int getConnectionCount;

        /**
         * 获取测试连接。
         *
         * @return 测试连接代理
         */
        @Override
        public Connection getConnection() {
            getConnectionCount++;
            return createConnection();
        }

        /**
         * 获取测试连接。
         *
         * @param username 用户名
         * @param password 密码
         * @return 测试连接代理
         */
        @Override
        public Connection getConnection(String username, String password) {
            getConnectionCount++;
            return createConnection();
        }

        /**
         * 获取日志输出器。
         *
         * @return 日志输出器
         */
        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        /**
         * 设置日志输出器。
         *
         * @param out 日志输出器
         */
        @Override
        public void setLogWriter(PrintWriter out) {
        }

        /**
         * 设置登录超时时间。
         *
         * @param seconds 超时秒数
         */
        @Override
        public void setLoginTimeout(int seconds) {
        }

        /**
         * 获取登录超时时间。
         *
         * @return 超时秒数
         */
        @Override
        public int getLoginTimeout() {
            return 0;
        }

        /**
         * 获取父级日志器。
         *
         * @return 父级日志器
         * @throws SQLFeatureNotSupportedException 测试数据源不支持日志器
         */
        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            throw new SQLFeatureNotSupportedException();
        }

        /**
         * 解包测试数据源。
         *
         * @param iface 目标类型
         * @param <T> 目标泛型
         * @return 解包结果
         * @throws SQLException 目标类型不匹配时抛出
         */
        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            if (iface.isInstance(this)) {
                return iface.cast(this);
            }
            throw new SQLException("不支持的解包类型");
        }

        /**
         * 判断是否支持解包。
         *
         * @param iface 目标类型
         * @return true 表示支持
         */
        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return iface.isInstance(this);
        }

        /**
         * 创建最小可用的连接代理，测试中不执行真实 JDBC 操作。
         *
         * @return 连接代理
         */
        private Connection createConnection() {
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class[]{Connection.class}, (proxy, method, args) -> null);
        }
    }
}
