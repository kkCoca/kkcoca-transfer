package io.kkcoca.transfer.database.datasource;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

/**
 * 可刷新数据源代理。
 * <p>
 * Spring Bean 身份保持稳定，运行期只替换内部 target，确保已创建的 JdbcTemplate、事务管理器和 DAO
 * 在后续获取连接时自动使用最新数据源。
 *
 * @author by AI.Coding
 * @date 2026-06-16
 */
public class RefreshableDataSource implements DataSource {

    /** 数据源名称，用于错误信息定位。 */
    private final String name;

    /** 当前真实数据源引用。 */
    private final AtomicReference<DataSource> targetReference = new AtomicReference<DataSource>();

    /**
     * 创建可刷新数据源代理。
     *
     * @param name 数据源名称
     */
    public RefreshableDataSource(String name) {
        this.name = name;
    }

    /**
     * 创建可刷新数据源代理并设置初始 target。
     *
     * @param name 数据源名称
     * @param targetDataSource 初始真实数据源
     */
    public RefreshableDataSource(String name, DataSource targetDataSource) {
        this.name = name;
        this.targetReference.set(targetDataSource);
    }

    /**
     * 原子刷新真实数据源。
     *
     * @param newTargetDataSource 新真实数据源
     * @return 被替换的旧数据源
     */
    public DataSource refresh(DataSource newTargetDataSource) {
        return targetReference.getAndSet(newTargetDataSource);
    }

    /**
     * 判断是否已经设置真实数据源。
     *
     * @return true 表示已设置 target
     */
    public boolean hasTargetDataSource() {
        return Objects.nonNull(targetReference.get());
    }

    /**
     * 获取当前真实数据源。
     *
     * @return 当前 target，未设置时返回 null
     */
    public DataSource getTargetDataSource() {
        return targetReference.get();
    }

    /**
     * 获取数据库连接。
     *
     * @return 数据库连接
     * @throws SQLException target 缺失或连接失败时抛出
     */
    @Override
    public Connection getConnection() throws SQLException {
        return requireTarget().getConnection();
    }

    /**
     * 使用指定账号获取数据库连接。
     *
     * @param username 用户名
     * @param password 密码
     * @return 数据库连接
     * @throws SQLException target 缺失或连接失败时抛出
     */
    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return requireTarget().getConnection(username, password);
    }

    /**
     * 获取日志输出器。
     *
     * @return 日志输出器
     * @throws SQLException target 缺失或读取失败时抛出
     */
    @Override
    public PrintWriter getLogWriter() throws SQLException {
        return requireTarget().getLogWriter();
    }

    /**
     * 设置日志输出器。
     *
     * @param out 日志输出器
     * @throws SQLException target 缺失或设置失败时抛出
     */
    @Override
    public void setLogWriter(PrintWriter out) throws SQLException {
        requireTarget().setLogWriter(out);
    }

    /**
     * 设置登录超时时间。
     *
     * @param seconds 超时秒数
     * @throws SQLException target 缺失或设置失败时抛出
     */
    @Override
    public void setLoginTimeout(int seconds) throws SQLException {
        requireTarget().setLoginTimeout(seconds);
    }

    /**
     * 获取登录超时时间。
     *
     * @return 超时秒数
     * @throws SQLException target 缺失或读取失败时抛出
     */
    @Override
    public int getLoginTimeout() throws SQLException {
        return requireTarget().getLoginTimeout();
    }

    /**
     * 获取父级日志器。
     *
     * @return 父级日志器
     * @throws SQLFeatureNotSupportedException 当前 target 不支持时抛出
     */
    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        try {
            return requireTarget().getParentLogger();
        } catch (SQLFeatureNotSupportedException e) {
            throw e;
        } catch (SQLException e) {
            SQLFeatureNotSupportedException unsupported = new SQLFeatureNotSupportedException(e.getMessage());
            unsupported.initCause(e);
            throw unsupported;
        }
    }

    /**
     * 解包当前代理或底层 target。
     *
     * @param iface 目标类型
     * @param <T> 目标泛型
     * @return 解包结果
     * @throws SQLException target 缺失或不支持目标类型时抛出
     */
    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        DataSource target = requireTarget();
        if (iface.isInstance(target)) {
            return iface.cast(target);
        }
        return target.unwrap(iface);
    }

    /**
     * 判断当前代理或底层 target 是否支持解包为指定类型。
     *
     * @param iface 目标类型
     * @return true 表示支持
     * @throws SQLException target 判断失败时抛出
     */
    @Override
    public boolean isWrapperFor(Class<?> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return true;
        }
        DataSource target = targetReference.get();
        if (Objects.isNull(target)) {
            return false;
        }
        return iface.isInstance(target) || target.isWrapperFor(iface);
    }

    /**
     * 获取当前真实数据源，缺失时抛出明确异常，避免调用方遇到空指针。
     *
     * @return 当前真实数据源
     * @throws SQLException target 未配置时抛出
     */
    private DataSource requireTarget() throws SQLException {
        DataSource target = targetReference.get();
        if (Objects.nonNull(target)) {
            return target;
        }
        throw new SQLException(name + " 未配置真实数据源，数据转储引擎尚未就绪");
    }
}
