package io.kkcoca.transfer.window;

import java.time.LocalTime;
import java.util.Objects;

/**
 * 从 cron 表达式解析出每日时间窗口的转换器。
 * <p>
 * 支持两种每日重复 cron 格式：
 * <ul>
 *   <li>Quartz 6 字段格式：{@code 秒 分 时 日 月 周}，日和月为 *，周为 ?，如 {@code "0 0 2 * * ?"}</li>
 *   <li>Unix 5 字段格式：{@code 分 时 日 月 周}，日和月为 *，周为 *，如 {@code "0 2 * * *"}</li>
 * </ul>
 * 不支持逗号多值字段、周级/月级/年级复杂 cron。
 * 解析后提取每日触发时间点（时:分:秒），构建 {@link TimeWindow}。
 * <p>
 * cron 校验逻辑委托 {@link DailyCronWindowValidator#isValidDailyCron(String)}。
 *
 * @author by AI.Coding
 * @date 2026-06-04
 */
public class DailyCronWindowParser {

    /**
     * 从两个每日 cron 表达式解析出时间窗口配置。
     * <p>
     * 支持 Quartz 6 字段格式（{@code 秒 分 时 * * ?}）和 Unix 5 字段格式（{@code 分 时 * * *}）。
     * 不支持逗号多值、周级/月级/年级表达式。
     * 如果任一 cron 表达式不是有效的每日 cron，返回 null。
     *
     * @param startCron              窗口开始 cron 表达式，如 "0 0 2 * * ?" 或 "0 2 * * *"
     * @param endCron                窗口结束 cron 表达式，如 "0 0 6 * * ?" 或 "0 6 * * *"
     * @param shutdownBufferMinutes  收尾缓冲分钟数，最小 1（spec 约束），小于 1 则 clamp 到 1
     * @return 时间窗口配置，无效输入时返回 null
     */
    public static TimeWindow parseDailyWindow(String startCron, String endCron, int shutdownBufferMinutes) {
        if (Objects.isNull(startCron) || Objects.isNull(endCron)) {
            return null;
        }

        LocalTime startTime = extractTimeFromDailyCron(startCron);
        LocalTime endTime = extractTimeFromDailyCron(endCron);

        if (Objects.isNull(startTime) || Objects.isNull(endTime)) {
            return null;
        }

        // 窗口结束时间必须晚于开始时间，否则时间窗口无意义
        if (!endTime.isAfter(startTime)) {
            return null;
        }

        // spec 约束：shutdownBufferMinutes 最小 1 分钟
        int buffer = Math.max(1, shutdownBufferMinutes);

        // 缓冲不得超过窗口时长的一半，防止 DRAINING 阶段占用过多执行时间
        long windowSeconds = endTime.toSecondOfDay() - startTime.toSecondOfDay();
        long windowMinutes = windowSeconds / 60;
        // 极短窗口（不到 1 分钟整分钟数）时，用秒级精度计算缓冲上限
        // 例：窗口 30 秒 → windowMinutes=0 → 一半=0 → clamp 到 0 → 构造器抛异常
        // 改用秒级：30 秒的一半=15 秒 → buffer=1（最小值）仍合法
        long maxBufferMinutes = windowSeconds / 120; // 一半的秒数转为分钟
        if (buffer > maxBufferMinutes) {
            buffer = (int) Math.max(1, maxBufferMinutes); // clamp 下限 1
        }
        if (!endTime.minusMinutes(buffer).isAfter(startTime)) {
            return null;
        }

        return new TimeWindow(startTime, endTime, buffer);
    }

    /**
     * 从两个每日 cron 表达式解析出时间窗口配置，使用默认收尾缓冲 10 分钟。
     *
     * @param startCron 窗口开始 cron 表达式
     * @param endCron   窗口结束 cron 表达式
     * @return 时间窗口配置，无效输入时返回 null
     */
    public static TimeWindow parseDailyWindow(String startCron, String endCron) {
        return parseDailyWindow(startCron, endCron, DailyCronWindowValidator.DEFAULT_SHUTDOWN_BUFFER_MINUTES);
    }

    /**
     * 校验 cron 表达式是否为有效的每日重复表达式。
     * <p>
     * 委托 {@link DailyCronWindowValidator#isValidDailyCron(String)} 实现。
     *
     * @param cronExpression cron 表达式
     * @return 是否为有效的每日重复表达式
     */
    public static boolean isValidDailyCron(String cronExpression) {
        return DailyCronWindowValidator.isValidDailyCron(cronExpression);
    }

    /**
     * 从每日 cron 表达式提取触发时间点。
     * <p>
     * 自动识别 Quartz 6 字段和 Unix 5 字段格式，提取时:分:秒（6 字段含秒）或时:分（5 字段秒默认 0）。
     * 只支持单值字段，不支持逗号多值。
     *
     * @param cronExpression 每日 cron 表达式
     * @return 触发时间点，格式无效或数值超范围时返回 null
     */
    private static LocalTime extractTimeFromDailyCron(String cronExpression) {
        if (!DailyCronWindowValidator.isValidDailyCron(cronExpression)) {
            return null;
        }

        String trimmed = cronExpression.trim();
        String[] fields = trimmed.split("[ \\t]+");

        // 根据 Quartz 6 字段或 Unix 5 字段分别解析
        if (DailyCronWindowValidator.QUARTZ_DAILY_CRON_PATTERN.matcher(trimmed).matches()) {
            // Quartz 格式：秒 分 时 * * ?
            int second = Integer.parseInt(fields[0]);
            int minute = Integer.parseInt(fields[1]);
            int hour = Integer.parseInt(fields[2]);
            // 范围校验作为防御性编程
            if (hour > 23 || minute > 59 || second > 59) {
                return null;
            }
            return LocalTime.of(hour, minute, second);
        } else {
            // Unix 格式：分 时 * * *
            int minute = Integer.parseInt(fields[0]);
            int hour = Integer.parseInt(fields[1]);
            // 范围校验作为防御性编程
            if (hour > 23 || minute > 59) {
                return null;
            }
            return LocalTime.of(hour, minute, 0);
        }
    }
}
