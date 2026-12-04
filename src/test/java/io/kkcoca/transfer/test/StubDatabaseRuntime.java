package io.kkcoca.transfer.test;

import io.kkcoca.transfer.database.DatabaseEnvironment;
import io.kkcoca.transfer.database.DatabaseRuntime;
import io.kkcoca.transfer.database.DatabaseStatus;
import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuning;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;

/** 可注入固定就绪状态和目标库调优策略的 Engine 数据库运行时测试桩。 */
public class StubDatabaseRuntime implements DatabaseRuntime {

    private final DatabaseTuning targetTuning;
    private boolean ready;
    private String blockedReason;

    public StubDatabaseRuntime(boolean ready) {
        this(ready, null);
    }

    public StubDatabaseRuntime(boolean ready, DatabaseTuning targetTuning) {
        this.ready = ready;
        this.targetTuning = targetTuning;
    }

    @Override
    public void initialize(DatabaseConfiguration configuration) {
    }

    @Override
    public DatabaseStatus getStatus() {
        return ready ? DatabaseStatus.configured(blockedReason).ready(blockedReason)
                : DatabaseStatus.unconfigured(blockedReason);
    }

    @Override
    public DatabaseEnvironment captureEnvironment() {
        return new DatabaseEnvironment(new DatabaseConfiguration(null, null), getStatus());
    }

    @Override
    public void activate(DatabaseConfiguration configuration) {
        ready = true;
    }

    @Override
    public void restoreEnvironment(DatabaseEnvironment environment) {
        ready = environment.getStatus().isReady();
    }

    @Override
    public void upgradeTarget(DatabaseConfiguration configuration) {
        ready = true;
    }

    @Override
    public DatabaseTuningResult beforeDispatch() {
        return targetTuning == null ? DatabaseTuningResult.success("ok") : targetTuning.apply();
    }

    @Override
    public DatabaseTuningResult handleDispatchEvent(DatabaseDispatchEvent event) {
        if (targetTuning == null || event == DatabaseDispatchEvent.SHUTDOWN_UNSAFE) {
            return DatabaseTuningResult.success("ok");
        }
        DatabaseTuningResult result = targetTuning.restore(event);
        if (!result.isSuccess() && event != DatabaseDispatchEvent.SYNC_DONE) {
            block(result.getMessage());
        }
        return result;
    }

    @Override
    public void block(String reason) {
        ready = false;
        blockedReason = reason;
    }

    public String getBlockedReason() {
        return blockedReason;
    }
}
