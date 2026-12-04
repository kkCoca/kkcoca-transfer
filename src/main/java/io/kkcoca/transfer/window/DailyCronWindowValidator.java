package io.kkcoca.transfer.window;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 每日 cron 表达式校验器，判断 cron 是否为合法的每日重复格式。
 * <p>
 * 支持两种每日重复 cron 格式：
 * <ul>
 *   <li>Quartz 6 字段格式：{@code 秒 分 时 日 月 周}，日和月为 *，周为 ?，如 {@code "0 0 2 * * ?"}</li>
 *   <li>Unix 5 字段格式：{@code 分 时 日 月 周}，日和月为 *，周为 *，如 {@code "0 2 * * *"}</li>
 * </ul>
 * 不支持逗号多值字段、周级/月级/年级复杂 cron。
 *
 * @author by AI.Coding
 * @date 2026-06-04
 */
final class DailyCronWindowValidator {

    /**
     * Quartz 6 字段每日 cron 的正则模式。
     * <p>
     * 格式：秒 分 时 * * ?，秒范围 0-59，分范围 0-59，时范围 0-23。
     * 日=*，月=*，周=?（Quartz 中 ? 表示"不指定"，与 * 不同但语义相同）。
     */
    static final Pattern QUARTZ_DAILY_CRON_PATTERN = Pattern.compile(
            "^([0-5]?[0-9])[ \\t]+([0-5]?[0-9])[ \\t]+([0-1]?[0-9]|2[0-3])[ \\t]+\\*[ \\t]+\\*[ \\t]+\\?$"
    );

    /**
     * Unix 5 字段每日 cron 的正则模式。
     * <p>
     * 格式：分 时 * * *，分范围 0-59，时范围 0-23。
     * 日=*，月=*，周=*。
     */
    static final Pattern UNIX_DAILY_CRON_PATTERN = Pattern.compile(
            "^([0-5]?[0-9])[ \\t]+([0-1]?[0-9]|2[0-3])[ \\t]+\\*[ \\t]+\\*[ \\t]+\\*$"
    );

    /** 默认收尾缓冲分钟数。 */
    public static final int DEFAULT_SHUTDOWN_BUFFER_MINUTES = 10;

    /** 私有构造器，工具类禁止实例化。 */
    private DailyCronWindowValidator() {
    }

    /**
     * 校验 cron 表达式是否为有效的每日重复表达式。
     * <p>
     * 支持两种格式：
     * <ul>
     *   <li>Quartz 6 字段：{@code 秒 分 时 * * ?}，秒 0-59，分 0-59，时 0-23</li>
     *   <li>Unix 5 字段：{@code 分 时 * * *}，分 0-59，时 0-23</li>
     * </ul>
     *
     * @param cronExpression cron 表达式
     * @return 是否为有效的每日重复表达式
     */
    public static boolean isValidDailyCron(String cronExpression) {
        if (Objects.isNull(cronExpression)) {
            return false;
        }
        String trimmed = cronExpression.trim();
        return QUARTZ_DAILY_CRON_PATTERN.matcher(trimmed).matches()
                || UNIX_DAILY_CRON_PATTERN.matcher(trimmed).matches();
    }
}
