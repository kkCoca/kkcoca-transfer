package io.kkcoca.transfer.database.tuning;

import java.util.Objects;

/** 按源库、目标库不同恢复时机协调一次调度的数据库调优。 */
public final class DatabaseTuningCoordinator {

    /** 在源库读取、清理阶段应用并恢复的调优策略。 */
    private final DatabaseTuning sourceTuning;

    /** 在目标库写入阶段应用并恢复的调优策略。 */
    private final DatabaseTuning targetTuning;

    /**
     * 创建源库和目标库调优协调器。
     *
     * @param sourceTuning 源库调优实现
     * @param targetTuning 目标库调优实现
     */
    public DatabaseTuningCoordinator(DatabaseTuning sourceTuning, DatabaseTuning targetTuning) {
        this.sourceTuning = Objects.requireNonNull(sourceTuning, "源库调优不能为空");
        this.targetTuning = Objects.requireNonNull(targetTuning, "目标库调优不能为空");
    }

    /**
     * 按源库、目标库顺序应用调优，并在目标库失败时补偿源库。
     *
     * @return 调优应用结果
     */
    public DatabaseTuningResult beforeDispatch() {
        DatabaseTuningResult sourceResult = sourceTuning.apply();
        if (!sourceResult.isSuccess()) {
            return sourceResult;
        }
        DatabaseTuningResult targetResult = targetTuning.apply();
        if (targetResult.isSuccess()) {
            return targetResult;
        }
        DatabaseTuningResult compensationResult = sourceTuning.restore(DatabaseDispatchEvent.TASK_START_FAILED);
        if (!compensationResult.isSuccess()) {
            return DatabaseTuningResult.blockingFailure(targetResult.getMessage()
                    + "；源库调优补偿失败：" + compensationResult.getMessage());
        }
        return targetResult;
    }

    /**
     * 按调度事件选择源库和目标库的恢复顺序。
     *
     * @param event 调度阶段事实
     * @return 调优恢复结果
     */
    public DatabaseTuningResult handle(DatabaseDispatchEvent event) {
        switch (event) {
            case SYNC_DONE:
                return targetTuning.restore(event);
            case CLEAN_DONE:
                return combine(sourceTuning.restore(event), targetTuning.restore(event));
            case TASK_START_FAILED:
            case SHUTDOWN_SAFE:
            case ENVIRONMENT_SWITCH:
                return combine(targetTuning.restore(event), sourceTuning.restore(event));
            case SHUTDOWN_UNSAFE:
                return combine(sourceTuning.restore(event), targetTuning.restore(event));
            default:
                throw new IllegalArgumentException("不支持的数据库调度事件：" + event);
        }
    }

    /**
     * 按执行顺序合并两侧数据库调优结果，保留首个失败。
     *
     * @param first 第一项执行结果
     * @param second 第二项执行结果
     * @return 合并后的执行结果
     */
    private DatabaseTuningResult combine(DatabaseTuningResult first, DatabaseTuningResult second) {
        if (!first.isSuccess()) {
            return first;
        }
        return second;
    }
}
