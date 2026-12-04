package io.kkcoca.transfer.window;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DailyCronWindowParser 单元测试。
 * <p>
 * isValidDailyCron 相关测试已迁移至 DailyCronWindowValidatorTest。
 *
 * @author by AI.Coding
 * @date 2026-05-30
 */
class DailyCronWindowParserTest {

    // ---- Quartz 6 字段格式测试 ----

    /** 测试 Quartz 6 字段格式解析（秒 分 时 * * ?）。 */
    @Test
    void shouldParseQuartzDailyCron() {
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "0 0 6 * * ?", 10);

        assertNotNull(config);
        assertEquals(LocalTime.of(2, 0, 0), config.getWindowStart());
        assertEquals(LocalTime.of(6, 0, 0), config.getWindowEnd());
        assertEquals(10, config.getShutdownBufferMinutes());
    }

    /** 测试 Quartz 格式带非零秒字段。 */
    @Test
    void shouldParseQuartzCronWithNonZeroSeconds() {
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("30 0 2 * * ?", "0 0 6 * * ?", 10);

        assertNotNull(config);
        assertEquals(LocalTime.of(2, 0, 30), config.getWindowStart());
    }

    // ---- Unix 5 字段格式测试 ----

    /** 测试 Unix 5 字段格式解析（分 时 * * *）。 */
    @Test
    void shouldParseUnixDailyCron() {
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("0 2 * * *", "0 6 * * *", 10);

        assertNotNull(config);
        assertEquals(LocalTime.of(2, 0, 0), config.getWindowStart());
        assertEquals(LocalTime.of(6, 0, 0), config.getWindowEnd());
        assertEquals(10, config.getShutdownBufferMinutes());
    }

    /** 测试 Unix 格式带非零分钟字段。 */
    @Test
    void shouldParseUnixCronWithNonZeroMinute() {
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("30 14 * * *", "0 18 * * *", 10);

        assertNotNull(config);
        assertEquals(LocalTime.of(14, 30, 0), config.getWindowStart());
    }

    // ---- 缓冲分钟数边界测试 ----

    /** 测试 shutdownBufferMinutes 传入 0 时被 clamp 到 1（spec 约束最小 1）。 */
    @Test
    void shouldClampBufferToMinOneWhenZero() {
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "0 0 6 * * ?", 0);

        assertNotNull(config);
        assertEquals(1, config.getShutdownBufferMinutes());
    }

    /** 测试 shutdownBufferMinutes 传入负数时被 clamp 到 1。 */
    @Test
    void shouldClampBufferToMinOneWhenNegative() {
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "0 0 6 * * ?", -5);

        assertNotNull(config);
        assertEquals(1, config.getShutdownBufferMinutes());
    }

    /** 测试缓冲超过窗口一半时自动裁剪。 */
    @Test
    void shouldTrimBufferWhenExceedsHalfWindow() {
        // 窗口 2 小时（02:00~04:00），缓冲 70 分钟超过一半（60 分钟）
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "0 0 4 * * ?", 70);

        assertNotNull(config);
        assertEquals(60, config.getShutdownBufferMinutes());
    }

    /** 测试缓冲恰好等于窗口一半时保留。 */
    @Test
    void shouldKeepBufferWhenEqualsHalfWindow() {
        // 窗口 2 小时（02:00~04:00），缓冲 60 分钟 = 一半
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "0 0 4 * * ?", 60);

        assertNotNull(config);
        assertEquals(60, config.getShutdownBufferMinutes());
    }

    // ---- 无效输入测试 ----

    /** 测试 null startCron 返回 null。 */
    @Test
    void shouldReturnNullWhenStartCronIsNull() {
        assertNull(DailyCronWindowParser.parseDailyWindow(null, "0 0 6 * * ?", 10));
    }

    /** 测试 null endCron 返回 null。 */
    @Test
    void shouldReturnNullWhenEndCronIsNull() {
        assertNull(DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", null, 10));
    }

    /** 测试空字符串 startCron 返回 null。 */
    @Test
    void shouldReturnNullWhenStartCronIsEmpty() {
        assertNull(DailyCronWindowParser.parseDailyWindow("", "0 0 6 * * ?", 10));
    }

    /** 测试非每日 cron（Quartz 带周字段 1）返回 null。 */
    @Test
    void shouldReturnNullWhenQuartzCronWithWeekdayField() {
        // "0 0 2 * * 1" 带周字段 MON，不是每日 cron
        assertNull(DailyCronWindowParser.parseDailyWindow("0 0 2 * * 1", "0 0 6 * * ?", 10));
    }

    /** 测试非每日 cron（Quartz 日字段非 *）返回 null。 */
    @Test
    void shouldReturnNullWhenQuartzCronWithDayField() {
        // "0 0 2 1 * ?" 日字段为 1，不是每日 cron
        assertNull(DailyCronWindowParser.parseDailyWindow("0 0 2 1 * ?", "0 0 6 * * ?", 10));
    }

    /** 测试非每日 cron（Unix 带周字段）返回 null。 */
    @Test
    void shouldReturnNullWhenUnixCronWithWeekdayField() {
        // "0 2 * * 1" 带周字段，不是每日 cron
        assertNull(DailyCronWindowParser.parseDailyWindow("0 2 * * 1", "0 6 * * *", 10));
    }

    /** 测试非每日 cron（Unix 日字段非 *）返回 null。 */
    @Test
    void shouldReturnNullWhenUnixCronWithDayField() {
        // "0 2 1 * *" 日字段为 1，不是每日 cron
        assertNull(DailyCronWindowParser.parseDailyWindow("0 2 1 * *", "0 6 * * *", 10));
    }

    /** 测试结束时间不晚于开始时间（相等）返回 null。 */
    @Test
    void shouldReturnNullWhenEndNotAfterStart() {
        assertNull(DailyCronWindowParser.parseDailyWindow("0 0 6 * * ?", "0 0 6 * * ?", 10));
    }

    /** 测试结束时间早于开始时间返回 null。 */
    @Test
    void shouldReturnNullWhenEndBeforeStart() {
        assertNull(DailyCronWindowParser.parseDailyWindow("0 0 8 * * ?", "0 0 2 * * ?", 10));
    }

    /** 测试超范围小时值（24）返回 null。 */
    @Test
    void shouldReturnNullWhenHourOutOfRange() {
        assertNull(DailyCronWindowParser.parseDailyWindow("0 0 24 * * ?", "0 0 6 * * ?", 10));
    }

    /** 测试超范围分钟值（60）返回 null。 */
    @Test
    void shouldReturnNullWhenMinuteOutOfRange() {
        assertNull(DailyCronWindowParser.parseDailyWindow("0 60 2 * * ?", "0 0 6 * * ?", 10));
    }

    /** 测试逗号多值字段返回 null（不支持）。 */
    @Test
    void shouldReturnNullWhenCronHasMultiValues() {
        assertNull(DailyCronWindowParser.parseDailyWindow("0,30 0 2 * * ?", "0 0 6 * * ?", 10));
    }

    /** 测试只有 4 个字段返回 null。 */
    @Test
    void shouldReturnNullWhenCronHasFourFields() {
        assertNull(DailyCronWindowParser.parseDailyWindow("0 2 * *", "0 6 * * *", 10));
    }

    // ---- isValidDailyCron 委托测试 ----

    /** 测试 isValidDailyCron 委托 DailyCronWindowValidator。 */
    @Test
    void shouldDelegateIsValidDailyCronToDailyCronWindowValidator() {
        // 验证 DailyCronWindowParser.isValidDailyCron 委托给 DailyCronWindowValidator
        assertTrue(DailyCronWindowParser.isValidDailyCron("0 0 2 * * ?"));
        assertTrue(DailyCronWindowParser.isValidDailyCron("0 2 * * *"));
        assertFalse(DailyCronWindowParser.isValidDailyCron(null));
        assertFalse(DailyCronWindowParser.isValidDailyCron("0 0 2 * * 1"));
    }

    // ---- 两参数版本测试 ----

    /** 测试 parseDailyWindow 两参数版本使用默认缓冲。 */
    @Test
    void shouldParseWithDefaultBufferTwoArg() {
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "0 0 6 * * ?");

        assertNotNull(config);
        assertEquals(10, config.getShutdownBufferMinutes());
        assertEquals(LocalTime.of(2, 0, 0), config.getWindowStart());
        assertEquals(LocalTime.of(6, 0, 0), config.getWindowEnd());
    }

    /** 测试两参数版本与三参数版本默认缓冲一致。 */
    @Test
    void shouldTwoArgAndThreeArgWithDefaultBufferBeEqual() {
        TimeWindow configTwoArg = DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "0 0 6 * * ?");
        TimeWindow configThreeArg = DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "0 0 6 * * ?", 10);

        assertEquals(configTwoArg, configThreeArg);
    }

    // ---- 极短窗口测试 ----

    /** 测试极短窗口不能让 DRAINING 触发时间早于窗口开始时间。 */
    @Test
    void shouldRejectVeryShortWindowWhenDrainTimeNotAfterStart() {
        // 窗口 30 秒（02:00:00 ~ 02:00:30），buffer 默认 10
        // 最小 1 分钟收尾缓冲会导致 drainTime=01:59:30，早于 windowStart，必须拒绝。
        assertNull(DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "30 0 2 * * ?", 10));
    }

    // ---- 混合格式测试 ----

    /** 测试 startCron 为 Quartz 格式、endCron 为 Unix 格式时能正常解析。 */
    @Test
    void shouldParseMixedQuartzAndUnixCron() {
        TimeWindow config = DailyCronWindowParser.parseDailyWindow("0 0 2 * * ?", "0 6 * * *", 10);

        assertNotNull(config);
        assertEquals(LocalTime.of(2, 0, 0), config.getWindowStart());
        assertEquals(LocalTime.of(6, 0, 0), config.getWindowEnd());
    }
}
