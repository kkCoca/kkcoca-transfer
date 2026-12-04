package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.definition.TransferRecord;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 数据转储同步读取结果，仅在 Sync 内部承载读取数据。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class SyncReadResult {

    /** 读取出的对象数据。 */
    private List<? extends TransferRecord> records = new ArrayList<TransferRecord>();
    /** 读取出的对象 ID 集合。 */
    private List<Long> objectIds = new ArrayList<Long>();
    /** 读取数量。 */
    private int readCount;
    /** 失败原因。 */
    private String failReason;

    /**
     * 创建读取成功结果。
     *
     * @param records 读取出的对象数据
     * @param objectIds 读取出的对象 ID 集合
     * @return 同步读取结果
     */
    public static SyncReadResult success(List<? extends TransferRecord> records, List<Long> objectIds) {
        SyncReadResult result = new SyncReadResult();
        result.records = CollectionUtils.isEmpty(records) ? new ArrayList<TransferRecord>() : records;
        result.objectIds = CollectionUtils.isEmpty(objectIds) ? new ArrayList<Long>() : new ArrayList<Long>(objectIds);
        result.readCount = result.records.size();
        return result;
    }

    /**
     * 创建读取失败结果。
     *
     * @param failReason 失败原因
     * @return 同步读取结果
     */
    public static SyncReadResult failure(String failReason) {
        SyncReadResult result = new SyncReadResult();
        result.failReason = failReason;
        return result;
    }

    /**
     * 判断读取是否失败。
     *
     * @return true 表示读取失败
     */
    public boolean hasFailure() { return StringUtils.hasText(failReason); }

    /**
     * 获取读取出的对象数据。
     *
     * @return 读取出的对象数据
     */
    public List<? extends TransferRecord> getRecords() { return records; }

    /**
     * 设置读取出的对象数据。
     *
     * @param records 读取出的对象数据
     */
    public void setRecords(List<? extends TransferRecord> records) { this.records = records; }

    /**
     * 获取读取出的对象 ID 集合。
     *
     * @return 读取出的对象 ID 集合
     */
    public List<Long> getObjectIds() { return objectIds; }

    /**
     * 设置读取出的对象 ID 集合。
     *
     * @param objectIds 读取出的对象 ID 集合
     */
    public void setObjectIds(List<Long> objectIds) { this.objectIds = objectIds; }

    /**
     * 获取读取数量。
     *
     * @return 读取数量
     */
    public int getReadCount() { return readCount; }

    /**
     * 设置读取数量。
     *
     * @param readCount 读取数量
     */
    public void setReadCount(int readCount) { this.readCount = readCount; }

    /**
     * 获取失败原因。
     *
     * @return 失败原因
     */
    public String getFailReason() { return failReason; }

    /**
     * 设置失败原因。
     *
     * @param failReason 失败原因
     */
    public void setFailReason(String failReason) { this.failReason = failReason; }
}
