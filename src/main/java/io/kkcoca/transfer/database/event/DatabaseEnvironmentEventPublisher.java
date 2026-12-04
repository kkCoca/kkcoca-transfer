package io.kkcoca.transfer.database.event;

/** 数据库环境事件同步发布入口。 */
public interface DatabaseEnvironmentEventPublisher {
    /**
     * 同步发布数据库环境切换事件。
     *
     * @param event 数据库环境切换事件
     */
    void publish(DatabaseEnvironmentChanged event);
}
