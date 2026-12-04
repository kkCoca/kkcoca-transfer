package io.kkcoca.transfer.database.tuning.source;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PostgreSQL源库配置级调优测试。 */
public class PostgresqlSourceDatabaseTuningTest {

    @Test
    public void applyShouldSkipAlterSystemWhenAllSettingsAlreadyMatch() {
        JdbcTemplate jdbcTemplate = Mockito.mock(JdbcTemplate.class);
        Mockito.when(jdbcTemplate.queryForList(ArgumentMatchers.anyString()))
                .thenReturn(settings("32", "2", "16384", "0.9"));

        DatabaseTuningResult result = new PostgresqlSourceDatabaseTuning(jdbcTemplate).apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertTrue(result.getMessage().contains("alreadySatisfied=4"));
        Mockito.verify(jdbcTemplate, Mockito.never()).execute(ArgumentMatchers.startsWith("ALTER SYSTEM"));
        Mockito.verify(jdbcTemplate, Mockito.never()).queryForObject(
                ArgumentMatchers.eq("SELECT pg_reload_conf()"), ArgumentMatchers.eq(Boolean.class));
    }

    @Test
    public void applyShouldAlterReloadAndVerifyChangedSettings() {
        JdbcTemplate jdbcTemplate = Mockito.mock(JdbcTemplate.class);
        Mockito.when(jdbcTemplate.queryForList(ArgumentMatchers.anyString()))
                .thenReturn(settings("1", "0", "1024", "0.5"),
                        settings("32", "2", "16384", "0.9"));
        Mockito.when(jdbcTemplate.queryForObject("SELECT pg_reload_conf()", Boolean.class))
                .thenReturn(Boolean.TRUE);

        DatabaseTuningResult result = new PostgresqlSourceDatabaseTuning(jdbcTemplate).apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertTrue(result.getMessage().contains("applied=4"));
        Mockito.verify(jdbcTemplate).execute("ALTER SYSTEM SET effective_io_concurrency = '32'");
        Mockito.verify(jdbcTemplate).execute("ALTER SYSTEM SET max_parallel_workers_per_gather = '2'");
        Mockito.verify(jdbcTemplate).execute("ALTER SYSTEM SET max_wal_size = '16GB'");
        Mockito.verify(jdbcTemplate).execute("ALTER SYSTEM SET checkpoint_completion_target = '0.9'");
        Mockito.verify(jdbcTemplate).queryForObject("SELECT pg_reload_conf()", Boolean.class);
    }

    @Test
    public void originalSettingsShouldBeLoggedBeforeFirstAlterSystem() {
        JdbcTemplate jdbcTemplate = Mockito.mock(JdbcTemplate.class);
        Mockito.when(jdbcTemplate.queryForList(ArgumentMatchers.anyString()))
                .thenReturn(settings("1", "0", "1024", "0.5"),
                        settings("32", "2", "16384", "0.9"));
        Mockito.when(jdbcTemplate.queryForObject("SELECT pg_reload_conf()", Boolean.class))
                .thenReturn(Boolean.TRUE);
        Logger logger = (Logger) LoggerFactory.getLogger(PostgresqlSourceDatabaseTuning.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        Mockito.doAnswer(invocation -> {
            Assert.assertEquals(4, countOriginalLogs(appender));
            return null;
        }).when(jdbcTemplate).execute(ArgumentMatchers.startsWith("ALTER SYSTEM"));

        try {
            new PostgresqlSourceDatabaseTuning(jdbcTemplate).apply();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    public void verificationShouldRetryUntilReloadedValuesBecomeVisible() {
        JdbcTemplate jdbcTemplate = Mockito.mock(JdbcTemplate.class);
        List<Map<String, Object>> original = settings("1", "0", "1024", "0.5");
        Mockito.when(jdbcTemplate.queryForList(ArgumentMatchers.anyString()))
                .thenReturn(original, original, settings("32", "2", "16384", "0.9"));
        Mockito.when(jdbcTemplate.queryForObject("SELECT pg_reload_conf()", Boolean.class))
                .thenReturn(Boolean.TRUE);

        DatabaseTuningResult result = new PostgresqlSourceDatabaseTuning(jdbcTemplate).apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertTrue(result.getMessage().contains("applied=4"));
        Mockito.verify(jdbcTemplate, Mockito.times(3)).queryForList(ArgumentMatchers.anyString());
    }

    @Test
    public void permissionFailureShouldBeRecordedWithoutBlockingDispatch() {
        JdbcTemplate jdbcTemplate = Mockito.mock(JdbcTemplate.class);
        Mockito.when(jdbcTemplate.queryForList(ArgumentMatchers.anyString()))
                .thenReturn(settings("1", "0", "1024", "0.5"));
        SQLException permissionDenied = new SQLException("permission denied", "42501");
        Mockito.doThrow(new BadSqlGrammarException("alter system", "ALTER SYSTEM", permissionDenied))
                .when(jdbcTemplate).execute(ArgumentMatchers.startsWith("ALTER SYSTEM"));

        DatabaseTuningResult result = new PostgresqlSourceDatabaseTuning(jdbcTemplate).apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertTrue(result.getMessage().contains("skipped=4"));
        Mockito.verify(jdbcTemplate, Mockito.times(4)).execute(ArgumentMatchers.startsWith("ALTER SYSTEM"));
        Mockito.verify(jdbcTemplate, Mockito.never()).queryForObject(
                ArgumentMatchers.eq("SELECT pg_reload_conf()"), ArgumentMatchers.eq(Boolean.class));
    }

    @Test
    public void reloadFailureShouldKeepOriginalValuesAndMarkVerificationFailure() {
        JdbcTemplate jdbcTemplate = Mockito.mock(JdbcTemplate.class);
        List<Map<String, Object>> original = settings("1", "0", "1024", "0.5");
        Mockito.when(jdbcTemplate.queryForList(ArgumentMatchers.anyString()))
                .thenReturn(original, original);
        SQLException reloadFailure = new SQLException("permission denied", "42501");
        Mockito.when(jdbcTemplate.queryForObject("SELECT pg_reload_conf()", Boolean.class))
                .thenThrow(new BadSqlGrammarException("reload", "SELECT pg_reload_conf()", reloadFailure));

        DatabaseTuningResult result = new PostgresqlSourceDatabaseTuning(jdbcTemplate).apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertTrue(result.getMessage().contains("verifyFailed=4"));
        Mockito.verify(jdbcTemplate, Mockito.times(2)).queryForList(ArgumentMatchers.anyString());
    }

    @Test
    public void restoreShouldRemainNoOpForPersistentConfiguration() {
        DatabaseTuningResult result = new PostgresqlSourceDatabaseTuning(
                Mockito.mock(JdbcTemplate.class)).restore(DatabaseDispatchEvent.CLEAN_DONE);

        Assert.assertTrue(result.isSuccess());
        Assert.assertTrue(result.getMessage().contains("无需恢复"));
    }

    @Test
    public void strategyShouldSupportOnlyPostgresql() {
        PostgresqlSourceDatabaseTuning tuning = new PostgresqlSourceDatabaseTuning(
                Mockito.mock(JdbcTemplate.class));

        Assert.assertTrue(tuning.supports(DatabaseType.POSTGRESQL));
        Assert.assertFalse(tuning.supports(DatabaseType.VASTBASE));
    }

    /** 构造pg_settings查询结果。 */
    private List<Map<String, Object>> settings(String effectiveIoConcurrency, String parallelWorkers,
            String maxWalSizeMb, String checkpointCompletionTarget) {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(setting("effective_io_concurrency", effectiveIoConcurrency, "", "configuration file"));
        rows.add(setting("max_parallel_workers_per_gather", parallelWorkers, "", "default"));
        rows.add(setting("max_wal_size", maxWalSizeMb, "MB", "configuration file"));
        rows.add(setting("checkpoint_completion_target", checkpointCompletionTarget, "", "default"));
        return rows;
    }

    /** 构造单个参数查询结果。 */
    private Map<String, Object> setting(String name, String value, String unit, String source) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("name", name);
        row.put("setting", value);
        row.put("unit", unit);
        row.put("source", source);
        return row;
    }

    /** 统计修改前原始值审计日志。 */
    private int countOriginalLogs(ListAppender<ILoggingEvent> appender) {
        int count = 0;
        for (ILoggingEvent event : appender.list) {
            if (event.getFormattedMessage().startsWith("PG_SOURCE_TUNING_ORIGINAL")) {
                count++;
            }
        }
        return count;
    }
}
