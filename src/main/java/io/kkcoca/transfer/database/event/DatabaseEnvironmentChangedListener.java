package io.kkcoca.transfer.database.event;

/** 同步处理数据库环境切换的监听器。 */
public interface DatabaseEnvironmentChangedListener {
    /**
     * 同步处理数据库环境切换，监听失败将阻止切换完成。
     *
     * @param event 数据库环境切换事件
     */
    void onDatabaseEnvironmentChanged(DatabaseEnvironmentChanged event);
}
