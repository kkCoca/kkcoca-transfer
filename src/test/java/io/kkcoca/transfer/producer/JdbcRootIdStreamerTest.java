package io.kkcoca.transfer.producer;

import io.kkcoca.transfer.stage.produce.JdbcRootIdStreamer;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** {@link JdbcRootIdStreamer} JDBC 流式查询测试。 */
class JdbcRootIdStreamerTest {

    @Test
    void shouldStreamFirstColumnWithSafeStatementAndJdbcParameterConversion() {
        RecordingDataSource dataSource = new RecordingDataSource();
        JdbcRootIdStreamer streamer = new JdbcRootIdStreamer(dataSource);
        streamer.setFetchSize(123);
        List<Long> ids = new ArrayList<Long>();

        streamer.stream("select ID from T_ORDER where CREATE_DATE < :createDate",
                Collections.<String, Object>singletonMap("createDate", new Date(1000L)), ids::add);

        assertEquals(ResultSet.TYPE_FORWARD_ONLY, dataSource.resultSetType);
        assertEquals(ResultSet.CONCUR_READ_ONLY, dataSource.resultSetConcurrency);
        assertEquals(123, dataSource.fetchSize);
        assertInstanceOf(Timestamp.class, dataSource.boundValue);
        assertEquals(Collections.singletonList(42L), ids);
    }

    @Test
    void shouldRejectMissingSqlOrHandler() {
        JdbcRootIdStreamer streamer = new JdbcRootIdStreamer(new RecordingDataSource());

        assertThrows(IllegalArgumentException.class,
                () -> streamer.stream(" ", Collections.emptyMap(), value -> { }));
        assertThrows(IllegalArgumentException.class,
                () -> streamer.stream("select ID from T_ORDER", Collections.emptyMap(), null));
    }

    private static class RecordingDataSource implements DataSource {
        private int resultSetType;
        private int resultSetConcurrency;
        private int fetchSize;
        private Object boundValue;

        @Override
        public Connection getConnection() {
            return proxy(Connection.class, new ConnectionHandler(this));
        }
        @Override public Connection getConnection(String username, String password) { return getConnection(); }
        @Override public PrintWriter getLogWriter() { return null; }
        @Override public void setLogWriter(PrintWriter out) { }
        @Override public void setLoginTimeout(int seconds) { }
        @Override public int getLoginTimeout() { return 0; }
        @Override public Logger getParentLogger() throws SQLFeatureNotSupportedException { throw new SQLFeatureNotSupportedException(); }
        @Override public <T> T unwrap(Class<T> iface) throws SQLException { throw new SQLException("unsupported"); }
        @Override public boolean isWrapperFor(Class<?> iface) { return false; }
    }

    private static class ConnectionHandler implements InvocationHandler {
        private final RecordingDataSource dataSource;
        private ConnectionHandler(RecordingDataSource dataSource) { this.dataSource = dataSource; }
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            if ("prepareStatement".equals(method.getName())) {
                dataSource.resultSetType = (Integer) args[1];
                dataSource.resultSetConcurrency = (Integer) args[2];
                return proxy(PreparedStatement.class, new StatementHandler(dataSource));
            }
            return defaultValue(method.getReturnType());
        }
    }

    private static class StatementHandler implements InvocationHandler {
        private final RecordingDataSource dataSource;
        private StatementHandler(RecordingDataSource dataSource) { this.dataSource = dataSource; }
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            if ("setObject".equals(method.getName())) {
                dataSource.boundValue = args[1];
                return null;
            }
            if ("setFetchSize".equals(method.getName())) {
                dataSource.fetchSize = (Integer) args[0];
                return null;
            }
            if ("executeQuery".equals(method.getName())) {
                return proxy(ResultSet.class, new ResultSetHandler());
            }
            return defaultValue(method.getReturnType());
        }
    }

    private static class ResultSetHandler implements InvocationHandler {
        private boolean read;
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            if ("next".equals(method.getName())) {
                if (read) { return false; }
                read = true;
                return true;
            }
            if ("getLong".equals(method.getName())) { return 42L; }
            return defaultValue(method.getReturnType());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class[] {type}, handler);
    }

    private static Object defaultValue(Class<?> returnType) {
        if (Boolean.TYPE.equals(returnType)) { return false; }
        if (Integer.TYPE.equals(returnType)) { return 0; }
        if (Long.TYPE.equals(returnType)) { return 0L; }
        return null;
    }
}
