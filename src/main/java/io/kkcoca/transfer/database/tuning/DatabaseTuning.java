package io.kkcoca.transfer.database.tuning;

/** 单侧数据库在一次调度前应用的性能调优，具体策略可选择持久化或阶段性恢复。 */
public interface DatabaseTuning {

    /**
     * 在任务调度前应用数据库调优。
     *
     * @return 调优应用结果
     */
    DatabaseTuningResult apply();

    /**
     * 按调度阶段恢复临时调优；持久化配置策略可以明确返回无需恢复。
     *
     * @param event 调度阶段事实
     * @return 调优恢复结果
     */
    DatabaseTuningResult restore(DatabaseDispatchEvent event);
}
