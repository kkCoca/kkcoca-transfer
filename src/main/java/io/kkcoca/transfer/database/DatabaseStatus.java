package io.kkcoca.transfer.database;

/** 数据库运行环境的可用性和转储就绪状态。 */
public final class DatabaseStatus {

    /** 源库和目标库连接参数是否已经完整配置。 */
    private final boolean configured;

    /** 当前数据库环境是否允许启动新的转储任务。 */
    private final boolean ready;

    /** 源库任务控制表是否已经完成初始化。 */
    private final boolean sourceControlReady;

    /** 最近一次源库、目标库版本检查结果，尚未检查时为空。 */
    private final DatabaseVersionStatus versionStatus;

    /** 面向状态查询和故障诊断的当前状态说明。 */
    private final String message;

    /**
     * 创建不可变数据库状态，仅由命名工厂和状态迁移方法调用。
     */
    private DatabaseStatus(boolean configured, boolean ready, boolean sourceControlReady,
            DatabaseVersionStatus versionStatus, String message) {
        this.configured = configured;
        this.ready = ready;
        this.sourceControlReady = sourceControlReady;
        this.versionStatus = versionStatus;
        this.message = message;
    }

    /**
     * 创建未配置状态。
     *
     * @param message 状态说明
     * @return 未配置数据库状态
     */
    public static DatabaseStatus unconfigured(String message) {
        return new DatabaseStatus(false, false, false, null, message);
    }

    /**
     * 创建已配置但尚未就绪状态。
     *
     * @param message 状态说明
     * @return 已配置数据库状态
     */
    public static DatabaseStatus configured(String message) {
        return new DatabaseStatus(true, false, false, null, message);
    }

    /**
     * 标记源库控制表已经准备完成。
     *
     * @return 更新后的不可变状态
     */
    public DatabaseStatus withSourceControlReady() {
        return new DatabaseStatus(configured, ready, true, versionStatus, message);
    }

    /**
     * 合并源库和目标库版本检查结果。
     *
     * @param value 数据库版本状态
     * @return 更新后的不可变状态
     */
    public DatabaseStatus withVersionStatus(DatabaseVersionStatus value) {
        String versionMessage = value == null ? message : value.getMessage();
        return new DatabaseStatus(configured, ready, sourceControlReady, value, versionMessage);
    }

    /**
     * 标记数据库环境允许启动转储任务。
     *
     * @param readyMessage 就绪说明
     * @return 就绪状态
     */
    public DatabaseStatus ready(String readyMessage) {
        return new DatabaseStatus(configured, true, sourceControlReady, versionStatus, readyMessage);
    }

    /**
     * 标记数据库环境不可启动转储任务，并保留已完成的准备事实。
     *
     * @param blockedMessage 阻断原因
     * @return 阻断状态
     */
    public DatabaseStatus blocked(String blockedMessage) {
        return new DatabaseStatus(configured, false, sourceControlReady, versionStatus, blockedMessage);
    }

    /** @return true 表示数据库连接已经配置 */
    public boolean isConfigured() {
        return configured;
    }

    /** @return true 表示允许启动转储任务 */
    public boolean isReady() {
        return ready;
    }

    /** @return true 表示源库控制表已经准备完成 */
    public boolean isSourceControlReady() {
        return sourceControlReady;
    }

    /** @return true 表示目标库版本已经准备完成 */
    public boolean isTargetPrepared() {
        return versionStatus != null && versionStatus.isTargetPrepared();
    }

    /** @return 源库版本号，尚未探测时返回 null */
    public String getSourceVersion() {
        return versionStatus == null ? null : versionStatus.getSourceVersion();
    }

    /** @return 目标库版本号，尚未探测时返回 null */
    public String getTargetVersion() {
        return versionStatus == null ? null : versionStatus.getTargetVersion();
    }

    /** @return true 表示源库与目标库版本冲突 */
    public boolean hasVersionConflict() {
        return versionStatus != null && versionStatus.hasConflict();
    }

    /** @return 当前数据库状态说明 */
    public String getMessage() {
        return message;
    }
}
