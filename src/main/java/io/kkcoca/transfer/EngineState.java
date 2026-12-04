package io.kkcoca.transfer;

/**
 * 引擎状态枚举：IDLE=空闲，RUNNING=窗口内运行，DRAINING=窗口结束收尾中。
 *
 * @author by AI.Coding
 * @date 2026-09-11
 */
public enum EngineState {
    /** 空闲状态，等待下一个窗口周期或手动启动。 */
    IDLE,
    /** 运行状态，正在领取和调度批次。 */
    RUNNING,
    /** 收尾状态，不再领取新批次，等待活跃批次完成。 */
    DRAINING
}
