package io.kkcoca.transfer.window;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TimeWindow 单元测试。
 *
 * @author by AI.Coding
 * @date 2026-05-30
 */
class TimeWindowTest {

    /** 测试无时限窗口只表达运行到Task收敛。 */
    @Test
    void shouldCreateUnlimitedWindowWithoutTimeBoundary() {
        TimeWindow window = TimeWindow.unlimited();

        assertTrue(window.isUnlimited());
        assertFalse(window.isLimited());
        assertThrows(IllegalStateException.class, window::getWindowStart);
        assertThrows(IllegalStateException.class, window::getWindowEnd);
        assertThrows(IllegalStateException.class, window::getDrainTime);
        assertTrue(window.toString().contains("unlimited=true"));
    }

    /** 测试正常构造和 getter。 */
    @Test
    void shouldConstructAndGetProperties() {
        TimeWindow config = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 10);

        assertTrue(config.isLimited());
        assertFalse(config.isUnlimited());
        assertEquals(LocalTime.of(2, 0), config.getWindowStart());
        assertEquals(LocalTime.of(6, 0), config.getWindowEnd());
        assertEquals(10, config.getShutdownBufferMinutes());
    }

    /** 测试 getDrainTime = windowEnd - shutdownBufferMinutes。 */
    @Test
    void shouldCalculateDrainTime() {
        TimeWindow config = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 10);

        // 06:00 - 10min = 05:50
        assertEquals(LocalTime.of(5, 50), config.getDrainTime());
    }

    /** 测试 getDrainTime 当缓冲为 1 分钟（最小值）。 */
    @Test
    void shouldCalculateDrainTimeWithMinimalBuffer() {
        TimeWindow config = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 1);

        // 06:00 - 1min = 05:59
        assertEquals(LocalTime.of(5, 59), config.getDrainTime());
    }

    /** 测试 getDrainTime 当缓冲为最小值 1 时接近 windowEnd。 */
    @Test
    void shouldCalculateDrainTimeNearWindowEndWithMinimalBuffer() {
        // 构造器不允许 shutdownBufferMinutes < 1，最小 buffer=1 时 drainTime = windowEnd - 1min
        TimeWindow config = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 1);

        assertEquals(LocalTime.of(5, 59), config.getDrainTime());
    }

    /** 测试 getWindowDurationMs = windowEnd - windowStart 的毫秒数。 */
    @Test
    void shouldCalculateWindowDurationMs() {
        TimeWindow config = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 10);

        // 4 小时 = 4 * 3600 * 1000 = 14400000ms
        assertEquals(14400000L, config.getWindowDurationMs());
    }

    /** 测试 getWindowDurationMs 当窗口为 30 分钟。 */
    @Test
    void shouldCalculateShortWindowDurationMs() {
        TimeWindow config = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(2, 30), 5);

        // 30 分钟 = 1800000ms
        assertEquals(1800000L, config.getWindowDurationMs());
    }

    /** 测试 equals 和 hashCode。 */
    @Test
    void shouldEqualsAndHashCode() {
        TimeWindow config1 = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 10);
        TimeWindow config2 = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 10);

        assertEquals(config1, config2);
        assertEquals(config1.hashCode(), config2.hashCode());
    }

    /** 测试 equals 不相等。 */
    @Test
    void shouldNotEqualsWhenDifferent() {
        TimeWindow config1 = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 10);
        TimeWindow config2 = new TimeWindow(LocalTime.of(3, 0), LocalTime.of(6, 0), 10);

        assertNotEquals(config1, config2);
    }

    /** 测试 equals(null) 返回 false。 */
    @Test
    void shouldNotEqualsNull() {
        TimeWindow config = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 10);

        assertNotEquals(config, null);
    }

    /** 测试 toString 包含关键信息。 */
    @Test
    void shouldToStringContainKeyInfo() {
        TimeWindow config = new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 10);

        String str = config.toString();
        assertTrue(str.contains("02:00"));
        assertTrue(str.contains("06:00"));
        assertTrue(str.contains("10"));
        assertTrue(str.contains("05:50"));
    }

    /** 测试构造器拒绝 null windowStart。 */
    @Test
    void shouldRejectNullWindowStart() {
        assertThrows(NullPointerException.class, () ->
                new TimeWindow(null, LocalTime.of(6, 0), 10));
    }

    /** 测试构造器拒绝 null windowEnd。 */
    @Test
    void shouldRejectNullWindowEnd() {
        assertThrows(NullPointerException.class, () ->
                new TimeWindow(LocalTime.of(2, 0), null, 10));
    }

    /** 测试构造器拒绝 windowEnd 不晚于 windowStart（相等）。 */
    @Test
    void shouldRejectWindowEndNotAfterStart() {
        assertThrows(IllegalArgumentException.class, () ->
                new TimeWindow(LocalTime.of(6, 0), LocalTime.of(6, 0), 10));
    }

    /** 测试构造器拒绝 windowEnd 早于 windowStart。 */
    @Test
    void shouldRejectWindowEndBeforeStart() {
        assertThrows(IllegalArgumentException.class, () ->
                new TimeWindow(LocalTime.of(8, 0), LocalTime.of(2, 0), 10));
    }

    /** 测试构造器拒绝 shutdownBufferMinutes < 1。 */
    @Test
    void shouldRejectShutdownBufferLessThanOne() {
        assertThrows(IllegalArgumentException.class, () ->
                new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), 0));
    }

    /** 测试构造器拒绝 shutdownBufferMinutes 为负数。 */
    @Test
    void shouldRejectNegativeShutdownBuffer() {
        assertThrows(IllegalArgumentException.class, () ->
                new TimeWindow(LocalTime.of(2, 0), LocalTime.of(6, 0), -5));
    }

    /** 测试构造器拒绝 DRAINING 触发时间不晚于窗口开始时间。 */
    @Test
    void shouldRejectDrainTimeNotAfterWindowStart() {
        assertThrows(IllegalArgumentException.class, () ->
                new TimeWindow(LocalTime.of(2, 0), LocalTime.of(2, 0, 30), 1));
    }
}
