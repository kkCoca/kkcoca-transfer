package io.kkcoca.transfer.window;

import java.time.Duration;
import java.time.LocalTime;
import java.util.Objects;

/**
 * 时间窗口持有类，包含每日迁移窗口的开始时间、结束时间和收尾缓冲分钟数。
 * <p>
 * 调度器内部基于每日固定时间点驱动，而非 cron 表达式直接触发。
 * cron 表达式在引擎入口通过 {@link DailyCronWindowParser} 转换为本对象。
 *
 * @author by AI.Coding
 * @date 2026-06-04
 */
public class TimeWindow {

    /** 无时限窗口单例。 */
    private static final TimeWindow UNLIMITED = new TimeWindow();

    /** 是否有时间限制。 */
    private final boolean limited;

    /** 每日窗口开始时间，如 02:00。 */
    private final LocalTime windowStart;

    /** 每日窗口结束时间，如 06:00。 */
    private final LocalTime windowEnd;

    /** 收尾缓冲分钟数，窗口结束前此分钟数进入 DRAINING。默认 10。 */
    private final int shutdownBufferMinutes;

    /** 创建无时限窗口。 */
    private TimeWindow() {
        this.limited = false;
        this.windowStart = null;
        this.windowEnd = null;
        this.shutdownBufferMinutes = 0;
    }

    /**
     * 构造时间窗口。
     * <p>
     * windowEnd 必须晚于 windowStart（不支持跨午夜窗口），shutdownBufferMinutes 必须 >= 1。
     * 此校验作为防御性防线，正常场景由 DailyCronWindowParser 在构造前已做校验。
     *
     * @param windowStart           每日窗口开始时间，不允许 null
     * @param windowEnd             每日窗口结束时间，不允许 null 且必须晚于 windowStart
     * @param shutdownBufferMinutes 收尾缓冲分钟数，最小 1
     * @throws NullPointerException     windowStart 或 windowEnd 为 null
     * @throws IllegalArgumentException windowEnd 不晚于 windowStart 或 shutdownBufferMinutes < 1
     */
    public TimeWindow(LocalTime windowStart, LocalTime windowEnd, int shutdownBufferMinutes) {
        Objects.requireNonNull(windowStart, "windowStart 不允许为 null");
        Objects.requireNonNull(windowEnd, "windowEnd 不允许为 null");
        // 不支持跨午夜窗口：windowEnd 必须晚于 windowStart
        if (!windowEnd.isAfter(windowStart)) {
            throw new IllegalArgumentException("windowEnd 必须晚于 windowStart，不支持跨午夜窗口");
        }
        // spec 约束：shutdownBufferMinutes 最小值为 1
        if (shutdownBufferMinutes < 1) {
            throw new IllegalArgumentException("shutdownBufferMinutes 最小值为 1");
        }
        if (!windowEnd.minusMinutes(shutdownBufferMinutes).isAfter(windowStart)) {
            throw new IllegalArgumentException("DRAINING 触发时间必须晚于 windowStart");
        }
        this.limited = true;
        this.windowStart = windowStart;
        this.windowEnd = windowEnd;
        this.shutdownBufferMinutes = shutdownBufferMinutes;
    }

    /**
     * 获取无时限窗口。
     *
     * @return 无时限窗口单例
     */
    public static TimeWindow unlimited() {
        return UNLIMITED;
    }

    /**
     * 判断是否为有时限窗口。
     *
     * @return true表示有明确开始、结束和Drain时间
     */
    public boolean isLimited() {
        return limited;
    }

    /**
     * 判断是否为无时限窗口。
     *
     * @return true表示运行到Task收敛后Drain
     */
    public boolean isUnlimited() {
        return !limited;
    }

    /**
     * 获取每日窗口开始时间。
     *
     * @return 窗口开始时间
     */
    public LocalTime getWindowStart() {
        requireLimited();
        return windowStart;
    }

    /**
     * 获取每日窗口结束时间。
     *
     * @return 窗口结束时间
     */
    public LocalTime getWindowEnd() {
        requireLimited();
        return windowEnd;
    }

    /**
     * 获取收尾缓冲分钟数。
     *
     * @return 缓冲分钟数
     */
    public int getShutdownBufferMinutes() {
        requireLimited();
        return shutdownBufferMinutes;
    }

    /**
     * 获取 DRAINING 触发时间点，等于 windowEnd - shutdownBufferMinutes。
     * <p>
     * 例如 windowEnd=06:00，shutdownBufferMinutes=10，则 drainTime=05:50。
     *
     * @return DRAINING 触发时间点
     */
    public LocalTime getDrainTime() {
        requireLimited();
        return windowEnd.minusMinutes(shutdownBufferMinutes);
    }

    /**
     * 获取窗口持续毫秒数，等于 windowEnd - windowStart 的毫秒数。
     * <p>
     * 用于 DRAINING 定时调度计算延迟。
     *
     * @return 窗口持续毫秒数
     */
    public long getWindowDurationMs() {
        requireLimited();
        return Duration.between(windowStart, windowEnd).toMillis();
    }

    /**
     * 校验当前窗口具备时间边界。
     */
    private void requireLimited() {
        if (isUnlimited()) {
            throw new IllegalStateException("无时限窗口不存在时间边界");
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (Objects.isNull(o) || getClass() != o.getClass()) {
            return false;
        }
        TimeWindow that = (TimeWindow) o;
        return limited == that.limited
                && shutdownBufferMinutes == that.shutdownBufferMinutes
                && Objects.equals(windowStart, that.windowStart)
                && Objects.equals(windowEnd, that.windowEnd);
    }

    @Override
    public int hashCode() {
        return Objects.hash(limited, windowStart, windowEnd, shutdownBufferMinutes);
    }

    @Override
    public String toString() {
        if (isUnlimited()) {
            return "TimeWindow{unlimited=true}";
        }
        return "TimeWindow{windowStart=" + windowStart
                + ", windowEnd=" + windowEnd
                + ", shutdownBufferMinutes=" + shutdownBufferMinutes
                + ", drainTime=" + getDrainTime()
                + "}";
    }
}
