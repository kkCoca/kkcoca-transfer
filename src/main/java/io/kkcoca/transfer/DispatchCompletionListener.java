package io.kkcoca.transfer;

/**
 * 调度周期完成监听器。
 *
 * @author by AI.Coding
 * @date 2026-09-11
 */
public interface DispatchCompletionListener {
    /**
     * 处理调度周期完成事件。
     *
     * @param startTimeMillis 周期开始时间
     * @param endTimeMillis 周期结束时间
     * @param taskConverged 当前Task是否已经收敛
     */
    void onCompleted(long startTimeMillis, long endTimeMillis, boolean taskConverged);
}
