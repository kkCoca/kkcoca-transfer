package io.kkcoca.transfer.util;

import io.kkcoca.transfer.control.exception.ControlException;

import java.util.Objects;

/**
 * 数据转储统一 ID 服务。
 *
 * @author by AI.Coding
 * @date 2026-05-07
 */
public class IdService {

    /** 时间戳左移位数。 */
    private static final int TIMESTAMP_SHIFT = 22;
    /** 本地 worker 左移位数。 */
    private static final int WORKER_SHIFT = 12;
    /** 单毫秒序列掩码。 */
    private static final long SEQUENCE_MASK = 4095L;
    /** 本地 worker 编号掩码。 */
    private static final long WORKER_NO_MASK = 1023L;

    /** 本地 worker 编号。 */
    private Long workerNo;
    /** 上次生成 ID 的毫秒时间。 */
    private long lastTimestamp = -1L;
    /** 同一毫秒内的递增序列。 */
    private long sequence;

    /**
     * 设置本地 worker 编号。
     *
     * @param workerNo 本地 worker 编号
     */
    public void setWorkerNo(Long workerNo) {
        if (Objects.isNull(workerNo) || workerNo.compareTo(0L) < 0 || workerNo.compareTo(WORKER_NO_MASK) > 0) {
            throw new ControlException("统一ID服务workerNo必须配置在0到" + WORKER_NO_MASK + "之间");
        }
        this.workerNo = workerNo;
    }

    /**
     * 生成下一个控制记录 ID。
     *
     * @return 控制记录 ID
     */
    public synchronized Long nextId() {
        if (Objects.isNull(workerNo)) {
            throw new ControlException("统一ID服务workerNo未配置");
        }
        long currentTime = System.currentTimeMillis();
        if (currentTime < lastTimestamp) {
            currentTime = lastTimestamp;
        }
        if (currentTime == lastTimestamp) {
            sequence = (sequence + 1L) & SEQUENCE_MASK;
            if (sequence == 0L) {
                // 同一毫秒序列耗尽时主动推进时间片，避免本地 ID 回绕重复。
                currentTime = waitNextMillis(lastTimestamp);
            }
        } else {
            sequence = 0L;
        }
        lastTimestamp = currentTime;
        return (currentTime << TIMESTAMP_SHIFT) | (workerNo << WORKER_SHIFT) | sequence;
    }


    /**
     * 生成任务控制记录 ID。
     *
     * @return 任务控制记录 ID
     */
    public Long nextTaskId() { return nextId(); }

    /**
     * 生成批次控制记录 ID。
     *
     * @return 批次控制记录 ID
     */
    public Long nextBatchId() { return nextId(); }

    /**
     * 生成对象明细 ID。
     *
     * @return 对象明细 ID
     */
    public Long nextItemId() { return nextId(); }

    /**
     * 等待下一个毫秒时间片。
     *
     * @param timestamp 当前时间片
     * @return 下一毫秒时间片
     */
    private long waitNextMillis(long timestamp) {
        long currentTime = System.currentTimeMillis();
        while (currentTime <= timestamp) {
            currentTime = System.currentTimeMillis();
        }
        return currentTime;
    }

}
