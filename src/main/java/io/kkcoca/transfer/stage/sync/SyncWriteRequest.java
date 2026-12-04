package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferRecord;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 数据转储同步写入请求，描述本次需要写入目标库的对象数据。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class SyncWriteRequest {

    /** 同步对象定义。 */
    private TransferObjectDefinition<?> definition;
    /** 本次同步调用上下文，用于保留 Task/Batch 范围归属。 */
    private SyncRequest syncRequest;
    /** 需要写入目标库的数据。 */
    private List<? extends TransferRecord> records = new ArrayList<TransferRecord>();

    /**
     * 创建同步写入请求。
     *
     * @param definition 同步对象定义
     * @param records 需要写入目标库的数据
     * @return 同步写入请求
     */
    public static SyncWriteRequest of(TransferObjectDefinition<?> definition, List<? extends TransferRecord> records) {
        return of(definition, null, records);
    }

    /** 创建携带同步调用上下文的写入请求。 */
    public static SyncWriteRequest of(TransferObjectDefinition<?> definition, SyncRequest syncRequest,
            List<? extends TransferRecord> records) {
        SyncWriteRequest request = new SyncWriteRequest();
        request.definition = definition;
        request.syncRequest = syncRequest;
        request.records = CollectionUtils.isEmpty(records) ? new ArrayList<TransferRecord>() : records;
        return request;
    }

    /**
     * 获取同步对象定义。
     *
     * @return 同步对象定义
     */
    public TransferObjectDefinition<?> getDefinition() { return definition; }

    /**
     * 设置同步对象定义。
     *
     * @param definition 同步对象定义
     */
    public void setDefinition(TransferObjectDefinition<?> definition) { this.definition = definition; }

    /** 获取本次同步调用上下文。 */
    public SyncRequest getSyncRequest() { return syncRequest; }

    /** 设置本次同步调用上下文。 */
    public void setSyncRequest(SyncRequest syncRequest) { this.syncRequest = syncRequest; }

    /**
     * 获取需要写入目标库的数据。
     *
     * @return 需要写入目标库的数据
     */
    public List<? extends TransferRecord> getRecords() { return records; }

    /**
     * 设置需要写入目标库的数据。
     *
     * @param records 需要写入目标库的数据
     */
    public void setRecords(List<? extends TransferRecord> records) { this.records = records; }
}
