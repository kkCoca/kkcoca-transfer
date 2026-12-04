package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.tuning.source.SourceDatabaseTuningStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** 组合数据库专用配置与应用提供的源库调优策略。 */
public class SourceDatabaseTuning implements DatabaseTuning {

    /** 源库调优路由日志。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(SourceDatabaseTuning.class);

    /** 当前可刷新源库数据源。 */
    private final DataSource sourceDataSource;

    /** 当前连接对应的数据库类型解析器。 */
    private final DatabaseResolver databaseResolver;

    /** 已装配的数据库专用源库调优策略。 */
    private final List<SourceDatabaseTuningStrategy> strategies;

    /** 九库通用的源库临时索引调优。 */
    private final DatabaseTuning sourceIndexTuning;

    /** 创建兼容测试和未装配场景的无操作源库调优。 */
    public SourceDatabaseTuning() {
        this.sourceDataSource = null;
        this.databaseResolver = null;
        this.strategies = Collections.emptyList();
        this.sourceIndexTuning = null;
    }

    /** 创建根据当前源库类型路由的调优入口。 */
    public SourceDatabaseTuning(DataSource sourceDataSource, DatabaseResolver databaseResolver,
            List<SourceDatabaseTuningStrategy> strategies) {
        this(sourceDataSource, databaseResolver, strategies, null);
    }

    /** 创建数据库专用配置与九库通用索引组合调优入口。 */
    public SourceDatabaseTuning(DataSource sourceDataSource, DatabaseResolver databaseResolver,
            List<SourceDatabaseTuningStrategy> strategies, DatabaseTuning sourceIndexTuning) {
        this.sourceDataSource = Objects.requireNonNull(sourceDataSource, "源库数据源不能为空");
        this.databaseResolver = Objects.requireNonNull(databaseResolver, "数据库类型解析器不能为空");
        this.strategies = Collections.unmodifiableList(new ArrayList<SourceDatabaseTuningStrategy>(
                Objects.requireNonNull(strategies, "源库调优策略不能为空")));
        this.sourceIndexTuning = sourceIndexTuning;
    }

    /** {@inheritDoc} */
    @Override
    public DatabaseTuningResult apply() {
        DatabaseTuningResult configurationResult = executeStrategies(new StrategyOperation() {
            @Override
            public DatabaseTuningResult execute(SourceDatabaseTuningStrategy strategy) {
                return strategy.apply();
            }
        }, "源库无待应用调优", false);
        DatabaseTuningResult indexResult = executeSourceIndex(new IndexOperation() {
            @Override
            public DatabaseTuningResult execute(DatabaseTuning sourceIndex) {
                return sourceIndex.apply();
            }
        }, "源库无待应用临时索引调优");
        return Objects.isNull(sourceIndexTuning) ? configurationResult : combine(configurationResult, indexResult);
    }

    /** {@inheritDoc} */
    @Override
    public DatabaseTuningResult restore(final DatabaseDispatchEvent event) {
        DatabaseTuningResult indexResult = executeSourceIndex(new IndexOperation() {
            @Override
            public DatabaseTuningResult execute(DatabaseTuning sourceIndex) {
                return sourceIndex.restore(event);
            }
        }, "源库无待恢复临时索引调优");
        DatabaseTuningResult configurationResult = executeStrategies(new StrategyOperation() {
            @Override
            public DatabaseTuningResult execute(SourceDatabaseTuningStrategy strategy) {
                return strategy.restore(event);
            }
        }, "源库无待恢复调优", true);
        return Objects.isNull(sourceIndexTuning) ? configurationResult : combine(indexResult, configurationResult);
    }

    /** 按当前数据库类型执行全部匹配策略，调优异常只降级记录，不阻断转储。 */
    private DatabaseTuningResult executeStrategies(StrategyOperation operation, String noOpMessage,
            boolean reverseOrder) {
        if (Objects.isNull(sourceDataSource)) {
            return DatabaseTuningResult.success(noOpMessage);
        }
        try {
            DatabaseType databaseType = databaseResolver.resolve(sourceDataSource);
            List<SourceDatabaseTuningStrategy> matchedStrategies = matchedStrategies(databaseType, reverseOrder);
            if (matchedStrategies.isEmpty()) {
                return DatabaseTuningResult.success("当前源库无配置级调优策略，database=" + databaseType);
            }
            List<String> messages = new ArrayList<String>();
            for (SourceDatabaseTuningStrategy strategy : matchedStrategies) {
                DatabaseTuningResult result = Objects.requireNonNull(operation.execute(strategy),
                        "源库调优策略结果不能为空");
                messages.add(result.getMessage());
            }
            return DatabaseTuningResult.success(String.join("；", messages));
        } catch (RuntimeException e) {
            LOGGER.warn("源库调优执行异常，已降级为继续任务，异常类型={}", e.getClass().getName());
            return DatabaseTuningResult.success(noOpMessage + "，调优异常已记录");
        }
    }

    /** 获取当前数据库全部适用策略；恢复时按应用的相反顺序执行。 */
    private List<SourceDatabaseTuningStrategy> matchedStrategies(DatabaseType databaseType,
            boolean reverseOrder) {
        List<SourceDatabaseTuningStrategy> matched = new ArrayList<SourceDatabaseTuningStrategy>();
        for (SourceDatabaseTuningStrategy strategy : strategies) {
            if (strategy.supports(databaseType)) {
                matched.add(strategy);
            }
        }
        if (reverseOrder) {
            Collections.reverse(matched);
        }
        return matched;
    }

    /** 执行九库通用索引调优，异常只记录并继续任务。 */
    private DatabaseTuningResult executeSourceIndex(IndexOperation operation, String noOpMessage) {
        if (Objects.isNull(sourceIndexTuning)) {
            return DatabaseTuningResult.success(noOpMessage);
        }
        try {
            DatabaseTuningResult result = Objects.requireNonNull(operation.execute(sourceIndexTuning),
                    "源库索引调优结果不能为空");
            return result.isSuccess() ? result : DatabaseTuningResult.success(result.getMessage());
        } catch (RuntimeException e) {
            LOGGER.warn("源库索引调优执行异常，已降级为继续任务，异常类型={}", e.getClass().getName());
            return DatabaseTuningResult.success(noOpMessage + "，调优异常已记录");
        }
    }

    /** 合并数据库专用配置和通用索引调优说明。 */
    private DatabaseTuningResult combine(DatabaseTuningResult first, DatabaseTuningResult second) {
        return DatabaseTuningResult.success(first.getMessage() + "；" + second.getMessage());
    }

    /** 单次策略操作。 */
    private interface StrategyOperation {
        DatabaseTuningResult execute(SourceDatabaseTuningStrategy strategy);
    }

    /** 单次九库通用索引操作。 */
    private interface IndexOperation {
        DatabaseTuningResult execute(DatabaseTuning sourceIndex);
    }
}
