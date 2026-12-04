package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.definition.TransferObjectDefinition;

/**
 * 数据转储同步读取请求，合并对象定义和本次调用范围。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class SyncReadRequest {

    /** 同步对象定义。 */
    private TransferObjectDefinition<?> definition;
    /** 同步调用请求。 */
    private SyncRequest syncRequest;

    /**
     * 创建同步读取请求。
     *
     * @param definition 同步对象定义
     * @param syncRequest 同步调用请求
     * @return 同步读取请求
     */
    public static SyncReadRequest of(TransferObjectDefinition<?> definition, SyncRequest syncRequest) {
        SyncReadRequest request = new SyncReadRequest();
        request.definition = definition;
        request.syncRequest = syncRequest;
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

    /**
     * 获取同步调用请求。
     *
     * @return 同步调用请求
     */
    public SyncRequest getSyncRequest() { return syncRequest; }

    /**
     * 设置同步调用请求。
     *
     * @param syncRequest 同步调用请求
     */
    public void setSyncRequest(SyncRequest syncRequest) { this.syncRequest = syncRequest; }
}
