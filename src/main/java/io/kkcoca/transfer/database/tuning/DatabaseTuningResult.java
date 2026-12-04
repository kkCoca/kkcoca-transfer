package io.kkcoca.transfer.database.tuning;

/** 数据库调优应用或恢复结果。 */
public final class DatabaseTuningResult {

    /** 本次调优或恢复动作是否完整成功。 */
    private final boolean success;

    /** 失败后是否必须阻断数据库环境，禁止后续任务启动。 */
    private final boolean blockingFailure;

    /** 调优执行结果或失败原因。 */
    private final String message;

    /** 创建不可变数据库调优结果。 */
    private DatabaseTuningResult(boolean success, boolean blockingFailure, String message) {
        this.success = success;
        this.blockingFailure = blockingFailure;
        this.message = message;
    }

    /**
     * 创建成功结果。
     *
     * @param message 执行说明
     * @return 成功结果
     */
    public static DatabaseTuningResult success(String message) {
        return new DatabaseTuningResult(true, false, message);
    }

    /**
     * 创建可恢复失败结果。
     *
     * @param message 失败说明
     * @return 可恢复失败结果
     */
    public static DatabaseTuningResult failure(String message) {
        return new DatabaseTuningResult(false, false, message);
    }

    /**
     * 创建必须阻断数据库环境的失败结果。
     *
     * @param message 失败说明
     * @return 阻断失败结果
     */
    public static DatabaseTuningResult blockingFailure(String message) {
        return new DatabaseTuningResult(false, true, message);
    }

    /** @return true 表示调优执行成功 */
    public boolean isSuccess() {
        return success;
    }

    /** @return true 表示失败后必须阻断数据库运行环境 */
    public boolean isBlockingFailure() {
        return blockingFailure;
    }

    /** @return 调优执行说明 */
    public String getMessage() {
        return message;
    }
}
