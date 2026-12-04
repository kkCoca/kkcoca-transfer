package io.kkcoca.transfer.stage.sync;

/**
 * 数据转储同步读取器，负责按 Sync 请求从源库读取对象数据。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public interface SyncReader {

    /**
     * 按同步读取请求读取源库数据。
     *
     * @param request 同步读取请求
     * @return 同步读取结果
     */
    SyncReadResult read(SyncReadRequest request);
}
