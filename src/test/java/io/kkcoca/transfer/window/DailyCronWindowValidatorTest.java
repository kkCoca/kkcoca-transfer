package io.kkcoca.transfer.window;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DailyCronWindowValidator 单元测试。
 *
 * @author by AI.Coding
 * @date 2026-06-01
 */
class DailyCronWindowValidatorTest {

    /** 测试 isValidDailyCron 对 Quartz 有效表达式返回 true。 */
    @Test
    void shouldValidateValidQuartzDailyCron() {
        assertTrue(DailyCronWindowValidator.isValidDailyCron("0 0 2 * * ?"));
        assertTrue(DailyCronWindowValidator.isValidDailyCron("30 0 14 * * ?"));
        assertTrue(DailyCronWindowValidator.isValidDailyCron("0 0 0 * * ?"));
        assertTrue(DailyCronWindowValidator.isValidDailyCron("59 59 23 * * ?"));
    }

    /** 测试 isValidDailyCron 对 Unix 有效表达式返回 true。 */
    @Test
    void shouldValidateValidUnixDailyCron() {
        assertTrue(DailyCronWindowValidator.isValidDailyCron("0 2 * * *"));
        assertTrue(DailyCronWindowValidator.isValidDailyCron("30 14 * * *"));
        assertTrue(DailyCronWindowValidator.isValidDailyCron("0 0 * * *"));
        assertTrue(DailyCronWindowValidator.isValidDailyCron("59 23 * * *"));
    }

    /** 测试 isValidDailyCron 对无效表达式返回 false。 */
    @Test
    void shouldRejectInvalidDailyCron() {
        assertFalse(DailyCronWindowValidator.isValidDailyCron(null));
        assertFalse(DailyCronWindowValidator.isValidDailyCron(""));
        // Quartz 带周字段
        assertFalse(DailyCronWindowValidator.isValidDailyCron("0 0 2 * * 1"));
        // Quartz 日字段非 *
        assertFalse(DailyCronWindowValidator.isValidDailyCron("0 0 2 1 * ?"));
        // Unix 带周字段
        assertFalse(DailyCronWindowValidator.isValidDailyCron("0 2 * * 1"));
        // Unix 日字段非 *
        assertFalse(DailyCronWindowValidator.isValidDailyCron("0 2 1 * *"));
        // 只有 4 个字段
        assertFalse(DailyCronWindowValidator.isValidDailyCron("0 2 * *"));
        // 逗号多值
        assertFalse(DailyCronWindowValidator.isValidDailyCron("0,30 0 2 * * ?"));
        // 超范围小时
        assertFalse(DailyCronWindowValidator.isValidDailyCron("0 0 24 * * ?"));
        // 超范围分钟
        assertFalse(DailyCronWindowValidator.isValidDailyCron("0 60 2 * * ?"));
        // 超范围秒
        assertFalse(DailyCronWindowValidator.isValidDailyCron("60 0 2 * * ?"));
    }

    /** 测试 DEFAULT_SHUTDOWN_BUFFER_MINUTES 常量值为 10。 */
    @Test
    void shouldHaveDefaultBufferMinutesAs10() {
        assertEquals(10, DailyCronWindowValidator.DEFAULT_SHUTDOWN_BUFFER_MINUTES);
    }
}
