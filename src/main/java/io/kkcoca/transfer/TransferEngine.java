package io.kkcoca.transfer;

import io.kkcoca.transfer.dto.TaskExecuteResult;

/**
 * 数据转储统一业务入口，Application 层通过此接口访问 Engine 的任务生命周期能力。
 * <p>
 * 实现类为 {@link io.kkcoca.transfer.task.TaskEngine}。
 *
 * @author by AI.Coding
 * @date 2026-09-11
 */
public interface TransferEngine {

    /**
     * 提交一次转储任务，创建 Task 和 Batch 账本。
     *
     * @param request 转储请求
     * @return 任务执行结果，空范围为零批次 DONE
     */
    TaskExecuteResult createTask(TransferRequest request);

    /**
     * 查询后台调度循环是否正在运行。
     *
     * @return true 表示调度循环活跃
     */
    boolean isDispatchRunning();

    /**
     * 查询是否有活跃批次（正在执行或待清理）。
     *
     * @return true 表示存在活跃批次
     */
    boolean hasActiveBatches();
}
