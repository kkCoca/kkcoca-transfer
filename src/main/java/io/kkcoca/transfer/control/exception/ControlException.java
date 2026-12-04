package io.kkcoca.transfer.control.exception;

/**
 * 数据转储控制模型异常。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public class ControlException extends RuntimeException {

    /**
     * 创建控制模型异常。
     *
     * @param message 异常说明
     */
    public ControlException(String message) {
        super(message);
    }

    /**
     * 创建包含原始异常的控制模型异常。
     *
     * @param message 异常说明
     * @param cause 原始异常
     */
    public ControlException(String message, Throwable cause) {
        super(message, cause);
    }
}
