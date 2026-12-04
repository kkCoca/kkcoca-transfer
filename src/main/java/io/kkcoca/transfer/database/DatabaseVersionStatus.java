package io.kkcoca.transfer.database;

/** 源库与目标库的版本检查结果。 */
public final class DatabaseVersionStatus {

    /** 目标库结构版本是否满足当前迁移程序的运行要求。 */
    private final boolean targetPrepared;

    /** 源库产品版本或业务结构版本。 */
    private final String sourceVersion;

    /** 目标库当前结构版本。 */
    private final String targetVersion;

    /** 源库与目标库版本关系是否阻止任务启动。 */
    private final boolean conflict;

    /** 版本检查结论或冲突原因。 */
    private final String message;

    /**
     * 创建数据库版本检查结果。
     *
     * @param targetPrepared 目标库版本是否满足迁移要求
     * @param sourceVersion 源库版本号
     * @param targetVersion 目标库版本号
     * @param conflict 两侧版本是否冲突
     * @param message 版本检查说明
     */
    public DatabaseVersionStatus(boolean targetPrepared, String sourceVersion,
            String targetVersion, boolean conflict, String message) {
        this.targetPrepared = targetPrepared;
        this.sourceVersion = sourceVersion;
        this.targetVersion = targetVersion;
        this.conflict = conflict;
        this.message = message;
    }

    /** @return true 表示目标库版本满足迁移要求 */
    public boolean isTargetPrepared() {
        return targetPrepared;
    }

    /** @return 源库版本号 */
    public String getSourceVersion() {
        return sourceVersion;
    }

    /** @return 目标库版本号 */
    public String getTargetVersion() {
        return targetVersion;
    }

    /** @return true 表示源库与目标库版本冲突 */
    public boolean hasConflict() {
        return conflict;
    }

    /** @return 版本检查说明 */
    public String getMessage() {
        return message;
    }
}
