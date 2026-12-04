package io.kkcoca.transfer.stage.verify;

/**
 * 数据转储 Verify 接口，定义 batch 进入清理前的校验契约。
 *
 * @author by AI.Coding
 * @date 2026-05-27
 */
public interface Verifier {

    /**
     * 执行 Verify。
     *
     * @param batchId 批次 ID
     * @return Verify 结果
     */
    VerifyResult verify(Long batchId);
}
