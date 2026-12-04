package io.kkcoca.transfer.database.tuning.source;

import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** PostgreSQL源库持久化配置基线调优。 */
public final class PostgresqlSourceDatabaseTuning implements SourceDatabaseTuningStrategy {

    /** PostgreSQL配置调优日志。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresqlSourceDatabaseTuning.class);

    /** 一次性读取全部目标参数，保证修改前原始值口径一致。 */
    private static final String SELECT_SETTINGS = "SELECT name, setting, COALESCE(unit,'') AS unit, source "
            + "FROM pg_settings WHERE name IN ('effective_io_concurrency',"
            + "'max_parallel_workers_per_gather','max_wal_size','checkpoint_completion_target')";

    /** 配置修改完成后的动态加载SQL。 */
    private static final String RELOAD_CONFIGURATION = "SELECT pg_reload_conf()";

    /** 已验证的PostgreSQL配置目标。 */
    private static final List<TuningParameter> PARAMETERS = Arrays.asList(
            new TuningParameter("effective_io_concurrency", "32", "32", ""),
            new TuningParameter("max_parallel_workers_per_gather", "2", "2", ""),
            new TuningParameter("max_wal_size", "16GB", "16384", "MB"),
            new TuningParameter("checkpoint_completion_target", "0.9", "0.9", ""));

    /** 当前可刷新源库JdbcTemplate。 */
    private final JdbcTemplate sourceJdbcTemplate;

    /** 创建PostgreSQL源库配置调优。 */
    public PostgresqlSourceDatabaseTuning(JdbcTemplate sourceJdbcTemplate) {
        this.sourceJdbcTemplate = Objects.requireNonNull(sourceJdbcTemplate, "源库JdbcTemplate不能为空");
    }

    /** {@inheritDoc} */
    @Override
    public boolean supports(DatabaseType databaseType) {
        return DatabaseType.POSTGRESQL == databaseType;
    }

    /** {@inheritDoc} */
    @Override
    public DatabaseTuningResult apply() {
        try {
            Map<String, SettingValue> originalSettings = loadSettings();
            logOriginalSettings(originalSettings);
            Map<String, ParameterOutcome> outcomes = applyRequiredChanges(originalSettings);
            boolean changed = containsChangedParameter(outcomes);
            boolean reloadSucceeded = false;
            if (changed) {
                reloadSucceeded = reloadConfiguration();
            }
            Map<String, SettingValue> effectiveSettings = changed
                    ? loadEffectiveSettings(outcomes, reloadSucceeded) : originalSettings;
            return report(originalSettings, effectiveSettings, outcomes);
        } catch (RuntimeException e) {
            LOGGER.warn("PG_SOURCE_TUNING_SUMMARY result=SKIPPED exceptionType={} sqlState={}",
                    e.getClass().getName(), sqlState(e));
            return DatabaseTuningResult.success("PostgreSQL配置调优异常，已记录告警并继续任务");
        }
    }

    /** {@inheritDoc} */
    @Override
    public DatabaseTuningResult restore(DatabaseDispatchEvent event) {
        return DatabaseTuningResult.success("PostgreSQL配置级调优为持久化修改，无需恢复");
    }

    /** 读取当前参数值及其配置来源。 */
    private Map<String, SettingValue> loadSettings() {
        List<Map<String, Object>> rows = sourceJdbcTemplate.queryForList(SELECT_SETTINGS);
        Map<String, SettingValue> settings = new LinkedHashMap<String, SettingValue>();
        for (Map<String, Object> row : rows) {
            String name = stringValue(row.get("name"));
            settings.put(name, new SettingValue(stringValue(row.get("setting")),
                    stringValue(row.get("unit")), stringValue(row.get("source"))));
        }
        return settings;
    }

    /** 只修改当前值未达到目标的参数。 */
    private Map<String, ParameterOutcome> applyRequiredChanges(Map<String, SettingValue> originalSettings) {
        Map<String, ParameterOutcome> outcomes = new LinkedHashMap<String, ParameterOutcome>();
        for (TuningParameter parameter : PARAMETERS) {
            SettingValue original = originalSettings.get(parameter.name);
            if (Objects.isNull(original)) {
                outcomes.put(parameter.name, ParameterOutcome.unsupported());
                continue;
            }
            if (parameter.isSatisfiedBy(original)) {
                outcomes.put(parameter.name, ParameterOutcome.alreadySatisfied());
                continue;
            }
            try {
                sourceJdbcTemplate.execute(parameter.alterSystemSql());
                outcomes.put(parameter.name, ParameterOutcome.changed());
            } catch (RuntimeException e) {
                outcomes.put(parameter.name, ParameterOutcome.failed(e));
            }
        }
        return outcomes;
    }

    /** 仅在至少一项ALTER SYSTEM成功后加载配置。 */
    private boolean reloadConfiguration() {
        try {
            Boolean reloaded = sourceJdbcTemplate.queryForObject(RELOAD_CONFIGURATION, Boolean.class);
            if (!Boolean.TRUE.equals(reloaded)) {
                LOGGER.warn("PG_SOURCE_TUNING_RELOAD result=FAILED reason=RETURNED_FALSE");
                return false;
            }
            return true;
        } catch (RuntimeException e) {
            LOGGER.warn("PG_SOURCE_TUNING_RELOAD result=FAILED exceptionType={} sqlState={}",
                    e.getClass().getName(), sqlState(e));
            return false;
        }
    }

    /** Reload成功后有界复查，避免配置重载信号传播延迟造成误报。 */
    private Map<String, SettingValue> loadEffectiveSettings(
            Map<String, ParameterOutcome> outcomes, boolean reloadSucceeded) {
        int attempts = reloadSucceeded ? 5 : 1;
        Map<String, SettingValue> effective = new LinkedHashMap<String, SettingValue>();
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                effective = loadSettings();
            } catch (RuntimeException e) {
                LOGGER.warn("PG_SOURCE_TUNING_VERIFY result=FAILED attempt={} exceptionType={} sqlState={}",
                        attempt, e.getClass().getName(), sqlState(e));
                return new LinkedHashMap<String, SettingValue>();
            }
            if (changedParametersEffective(outcomes, effective) || attempt == attempts) {
                return effective;
            }
            if (!waitBeforeVerification(attempt)) {
                return effective;
            }
        }
        return effective;
    }

    /** 判断所有已执行ALTER SYSTEM的参数是否已达到目标值。 */
    private boolean changedParametersEffective(Map<String, ParameterOutcome> outcomes,
            Map<String, SettingValue> effectiveSettings) {
        for (TuningParameter parameter : PARAMETERS) {
            ParameterOutcome outcome = outcomes.get(parameter.name);
            if (outcome.changed && !parameter.isSatisfiedBy(effectiveSettings.get(parameter.name))) {
                return false;
            }
        }
        return true;
    }

    /** 在下一次配置验证前进行短暂等待，最多增加400毫秒启动耗时。 */
    private boolean waitBeforeVerification(int completedAttempt) {
        try {
            Thread.sleep(100L);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("PG_SOURCE_TUNING_VERIFY result=INTERRUPTED completedAttempt={}", completedAttempt);
            return false;
        }
    }

    /** 在执行首条ALTER SYSTEM前记录全部参数原始值和配置来源。 */
    private void logOriginalSettings(Map<String, SettingValue> originalSettings) {
        for (TuningParameter parameter : PARAMETERS) {
            SettingValue original = originalSettings.get(parameter.name);
            LOGGER.info("PG_SOURCE_TUNING_ORIGINAL parameter={} original={} target={} source={}",
                    parameter.name, display(original), parameter.targetDisplay, source(original));
        }
    }

    /** 输出参数级原值、目标值、实际值和最终结果。 */
    private DatabaseTuningResult report(Map<String, SettingValue> originals,
            Map<String, SettingValue> effectiveSettings, Map<String, ParameterOutcome> outcomes) {
        int applied = 0;
        int alreadySatisfied = 0;
        int skipped = 0;
        int verifyFailed = 0;
        for (TuningParameter parameter : PARAMETERS) {
            SettingValue original = originals.get(parameter.name);
            SettingValue effective = effectiveSettings.get(parameter.name);
            ParameterOutcome outcome = outcomes.get(parameter.name);
            TuningResult result = outcome.finalResult(parameter, effective);
            if (result == TuningResult.APPLIED) {
                applied++;
            } else if (result == TuningResult.ALREADY_SATISFIED) {
                alreadySatisfied++;
            } else if (result == TuningResult.VERIFY_FAILED) {
                verifyFailed++;
            } else {
                skipped++;
            }
            logParameter(parameter, original, effective, outcome, result);
        }
        String summary = "PostgreSQL配置调优完成，total=" + PARAMETERS.size()
                + ", applied=" + applied + ", alreadySatisfied=" + alreadySatisfied
                + ", skipped=" + skipped + ", verifyFailed=" + verifyFailed;
        LOGGER.info("PG_SOURCE_TUNING_SUMMARY total={} applied={} alreadySatisfied={} skipped={} verifyFailed={}",
                PARAMETERS.size(), applied, alreadySatisfied, skipped, verifyFailed);
        return DatabaseTuningResult.success(summary);
    }

    /** 按执行结果输出参数级日志，失败日志不包含连接信息。 */
    private void logParameter(TuningParameter parameter, SettingValue original, SettingValue effective,
            ParameterOutcome outcome, TuningResult result) {
        String pattern = "PG_SOURCE_TUNING parameter={} original={} target={} effective={} source={} "
                + "result={} sqlState={} exceptionType={}";
        Object[] arguments = new Object[] {parameter.name, display(original), parameter.targetDisplay,
                display(effective), source(original), result, outcome.sqlState, outcome.exceptionType};
        if (result.isWarning()) {
            LOGGER.warn(pattern, arguments);
        } else {
            LOGGER.info(pattern, arguments);
        }
    }

    /** 判断是否有参数已经写入postgresql.auto.conf。 */
    private boolean containsChangedParameter(Map<String, ParameterOutcome> outcomes) {
        for (ParameterOutcome outcome : outcomes.values()) {
            if (outcome.changed) {
                return true;
            }
        }
        return false;
    }

    /** 将查询结果安全转换为字符串。 */
    private String stringValue(Object value) {
        return Objects.isNull(value) ? "" : String.valueOf(value).trim();
    }

    /** 显示参数值和单位。 */
    private String display(SettingValue value) {
        if (Objects.isNull(value)) {
            return "UNKNOWN";
        }
        return value.setting + value.unit;
    }

    /** 显示原配置来源。 */
    private String source(SettingValue value) {
        return Objects.isNull(value) || value.source.isEmpty() ? "UNKNOWN" : value.source;
    }

    /** 从异常链提取SQLState。 */
    private static String sqlState(RuntimeException exception) {
        Throwable current = exception;
        while (Objects.nonNull(current)) {
            if (current instanceof SQLException) {
                String state = ((SQLException) current).getSQLState();
                return Objects.isNull(state) ? "UNKNOWN" : state;
            }
            current = current.getCause();
        }
        return "UNKNOWN";
    }

    /** 单个目标参数。 */
    private static final class TuningParameter {
        private final String name;
        private final String targetDisplay;
        private final BigDecimal targetValue;
        private final String targetUnit;

        private TuningParameter(String name, String targetDisplay, String targetValue, String targetUnit) {
            this.name = name;
            this.targetDisplay = targetDisplay;
            this.targetValue = new BigDecimal(targetValue);
            this.targetUnit = targetUnit;
        }

        private boolean isSatisfiedBy(SettingValue value) {
            if (Objects.isNull(value)) {
                return false;
            }
            try {
                return normalize(value).compareTo(targetValue) == 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }

        private BigDecimal normalize(SettingValue value) {
            BigDecimal current = new BigDecimal(value.setting);
            if (targetUnit.equalsIgnoreCase(value.unit)) {
                return current;
            }
            if ("MB".equalsIgnoreCase(targetUnit) && "GB".equalsIgnoreCase(value.unit)) {
                return current.multiply(BigDecimal.valueOf(1024L));
            }
            if ("MB".equalsIgnoreCase(targetUnit) && "kB".equalsIgnoreCase(value.unit)) {
                return current.divide(BigDecimal.valueOf(1024L), 6, RoundingMode.HALF_UP);
            }
            return current;
        }

        private String alterSystemSql() {
            return "ALTER SYSTEM SET " + name + " = '" + targetDisplay + "'";
        }
    }

    /** 修改前或修改后的单个参数值。 */
    private static final class SettingValue {
        private final String setting;
        private final String unit;
        private final String source;

        private SettingValue(String setting, String unit, String source) {
            this.setting = setting;
            this.unit = unit;
            this.source = source;
        }
    }

    /** 单个参数ALTER SYSTEM执行结果。 */
    private static final class ParameterOutcome {
        private final boolean changed;
        private final TuningResult initialResult;
        private final String sqlState;
        private final String exceptionType;

        private ParameterOutcome(boolean changed, TuningResult initialResult,
                String sqlState, String exceptionType) {
            this.changed = changed;
            this.initialResult = initialResult;
            this.sqlState = sqlState;
            this.exceptionType = exceptionType;
        }

        private static ParameterOutcome changed() {
            return new ParameterOutcome(true, TuningResult.APPLIED, "NONE", "NONE");
        }

        private static ParameterOutcome alreadySatisfied() {
            return new ParameterOutcome(false, TuningResult.ALREADY_SATISFIED, "NONE", "NONE");
        }

        private static ParameterOutcome unsupported() {
            return new ParameterOutcome(false, TuningResult.SKIPPED_UNSUPPORTED, "NONE", "NONE");
        }

        private static ParameterOutcome failed(RuntimeException exception) {
            String state = sqlState(exception);
            TuningResult result = "42501".equals(state)
                    ? TuningResult.SKIPPED_INSUFFICIENT_PRIVILEGE : TuningResult.SKIPPED_ERROR;
            return new ParameterOutcome(false, result, state, exception.getClass().getName());
        }

        private TuningResult finalResult(TuningParameter parameter, SettingValue effective) {
            if (!changed) {
                return initialResult;
            }
            return Objects.nonNull(effective) && parameter.isSatisfiedBy(effective)
                    ? TuningResult.APPLIED : TuningResult.VERIFY_FAILED;
        }
    }

    /** 单个参数的稳定诊断结果。 */
    private enum TuningResult {
        APPLIED(false),
        ALREADY_SATISFIED(false),
        SKIPPED_INSUFFICIENT_PRIVILEGE(true),
        SKIPPED_UNSUPPORTED(true),
        SKIPPED_ERROR(true),
        VERIFY_FAILED(true);

        private final boolean warning;

        TuningResult(boolean warning) {
            this.warning = warning;
        }

        private boolean isWarning() {
            return warning;
        }
    }
}
