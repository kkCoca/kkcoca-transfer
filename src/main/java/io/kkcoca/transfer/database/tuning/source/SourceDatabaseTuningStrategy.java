package io.kkcoca.transfer.database.tuning.source;

import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;

/** 单一源库类型的专用调优策略。 */
public interface SourceDatabaseTuningStrategy {

    /** 判断当前策略是否支持指定数据库类型。 */
    boolean supports(DatabaseType databaseType);

    /** 应用当前数据库类型的源库调优。 */
    DatabaseTuningResult apply();

    /** 按调度阶段处理当前数据库类型的恢复动作。 */
    DatabaseTuningResult restore(DatabaseDispatchEvent event);
}
