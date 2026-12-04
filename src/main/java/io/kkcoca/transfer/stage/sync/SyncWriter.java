package io.kkcoca.transfer.stage.sync;

/**
 * 数据转储同步写入器，负责将 Sync 读取结果写入目标库。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public interface SyncWriter {

    /**
     * 写入同步对象数据。
     *
     * @param request 同步写入请求
     * @return 同步写入结果
     */
    SyncWriteResult write(SyncWriteRequest request);
}
