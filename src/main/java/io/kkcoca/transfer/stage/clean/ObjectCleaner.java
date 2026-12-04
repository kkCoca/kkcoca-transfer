package io.kkcoca.transfer.stage.clean;

/**
 * 数据转储对象清理器，按 item 记录范围清理源库业务数据。
 *
 * @author by AI.Coding
 * @date 2026-05-26
 */
public interface ObjectCleaner {

    /**
     * 清理单个对象明细范围内的源库业务数据。
     *
     * @param request 清理请求
     * @return 清理结果
     */
    ObjectCleanResult clean(ObjectCleanRequest request);
}
