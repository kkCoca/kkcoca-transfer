package io.kkcoca.transfer;

import io.kkcoca.transfer.dto.TaskExecuteResult;

/**
 * 窗口任务启动器。
 * <p>
 * 调度器只负责窗口状态机，实际 TransferRequest 由编排层基于运行期配置生成。
 *
 * @author by AI.Coding
 * @date 2026-09-11
 */
public interface WindowTaskStarter {
    /**
     * 创建本次窗口转储任务。
     *
     * @return 任务创建结果，空范围为零批次 DONE
     */
    TaskExecuteResult startWindowTask();

    /**
     * 创建立即触发的转储任务。
     *
     * @return 任务创建结果，空范围为零批次 DONE
     */
    TaskExecuteResult startImmediateTask();
}
