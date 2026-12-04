package io.kkcoca.transfer.database;

import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;

/** 数据转储运行过程中数据库环境的唯一业务入口。 */
public interface DatabaseRuntime {

    /**
     * 根据启动配置检查数据库并初始化源库控制表，不执行目标库迁移前结构准备。
     *
     * @param configuration 启动期数据库配置
     */
    void initialize(DatabaseConfiguration configuration);

    /**
     * 获取当前数据库运行状态。
     *
     * @return 不可变数据库状态
     */
    DatabaseStatus getStatus();

    /**
     * 捕获当前数据库环境，供配置失败时恢复。
     *
     * @return 当前数据库环境
     */
    DatabaseEnvironment captureEnvironment();

    /**
     * 激活新的源库和目标库连接，并完成迁移前准备。
     *
     * @param configuration 目标数据库配置
     */
    void activate(DatabaseConfiguration configuration);

    /**
     * 恢复此前捕获的数据库环境。
     *
     * @param environment 待恢复环境
     */
    void restoreEnvironment(DatabaseEnvironment environment);

    /**
     * 使用指定连接执行目标库升级。
     *
     * @param configuration 升级使用的数据库配置
     */
    void upgradeTarget(DatabaseConfiguration configuration);

    /**
     * 在任务调度前应用源库和目标库调优。
     *
     * @return 调优应用结果
     */
    DatabaseTuningResult beforeDispatch();

    /**
     * 按任务阶段恢复对应数据库调优。
     *
     * @param event 数据库调度阶段事实
     * @return 调优恢复结果
     */
    DatabaseTuningResult handleDispatchEvent(DatabaseDispatchEvent event);

    /**
     * 将数据库运行环境标记为不可调度。
     *
     * @param reason 阻断原因
     */
    void block(String reason);
}
