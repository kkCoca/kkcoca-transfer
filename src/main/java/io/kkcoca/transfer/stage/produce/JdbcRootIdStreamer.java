package io.kkcoca.transfer.stage.produce;

import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterUtils;
import org.springframework.jdbc.core.namedparam.ParsedSql;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Collections;
import java.util.Date;
import java.util.Map;
import java.util.function.Consumer;

/** JDBC 根对象 ID 流式读取组件，只负责执行范围 SQL 并逐行输出第一列 ID。 */
public class JdbcRootIdStreamer {

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private int fetchSize = 500;

    public JdbcRootIdStreamer(DataSource dataSource) {
        if (dataSource == null) {
            throw new IllegalArgumentException("源库数据源不能为空");
        }
        this.jdbcTemplate = new NamedParameterJdbcTemplate(dataSource);
    }

    /** 设置 JDBC 抓取行数。 */
    public void setFetchSize(int fetchSize) {
        if (fetchSize > 0) {
            this.fetchSize = fetchSize;
        }
    }

    /** 执行范围 SQL 并逐行输出第一列 Long ID。 */
    public void stream(String sql, Map<String, Object> parameters, final Consumer<Long> handler) {
        if (sql == null || sql.trim().isEmpty()) {
            throw new IllegalArgumentException("根对象ID查询SQL不能为空");
        }
        if (handler == null) {
            throw new IllegalArgumentException("根对象ID处理器不能为空");
        }
        Map<String, Object> safeParameters = parameters == null
                ? Collections.<String, Object>emptyMap() : parameters;
        MapSqlParameterSource parameterSource = new MapSqlParameterSource(safeParameters);
        ParsedSql parsedSql = NamedParameterUtils.parseSqlStatement(sql);
        String executableSql = NamedParameterUtils.substituteNamedParameters(parsedSql, parameterSource);
        Object[] values = NamedParameterUtils.buildValueArray(parsedSql, parameterSource, null);

        jdbcTemplate.getJdbcTemplate().query(connection -> {
            PreparedStatement statement = connection.prepareStatement(executableSql,
                    ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            for (int index = 0; index < values.length; index++) {
                statement.setObject(index + 1, toJdbcValue(values[index]));
            }
            statement.setFetchSize(fetchSize);
            return statement;
        }, new RowCallbackHandler() {
            @Override
            public void processRow(ResultSet resultSet) throws SQLException {
                handler.accept(resultSet.getLong(1));
            }
        });
    }

    private Object toJdbcValue(Object value) {
        if (value instanceof Date && !(value instanceof java.sql.Date)
                && !(value instanceof java.sql.Time) && !(value instanceof Timestamp)) {
            return new Timestamp(((Date) value).getTime());
        }
        return value;
    }
}
