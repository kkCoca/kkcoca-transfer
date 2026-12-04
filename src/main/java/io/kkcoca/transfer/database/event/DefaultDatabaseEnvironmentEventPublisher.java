package io.kkcoca.transfer.database.event;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** 按装配顺序同步通知所有数据库环境监听器。 */
public final class DefaultDatabaseEnvironmentEventPublisher implements DatabaseEnvironmentEventPublisher {

    /** 按依赖注入顺序同步执行的不可变监听器集合。 */
    private final List<DatabaseEnvironmentChangedListener> listeners;

    /**
     * 创建同步数据库环境事件发布器。
     *
     * @param listeners 按装配顺序执行的监听器
     */
    public DefaultDatabaseEnvironmentEventPublisher(List<DatabaseEnvironmentChangedListener> listeners) {
        this.listeners = Objects.isNull(listeners)
                ? Collections.<DatabaseEnvironmentChangedListener>emptyList()
                : Collections.unmodifiableList(new ArrayList<DatabaseEnvironmentChangedListener>(listeners));
    }

    /** {@inheritDoc} */
    @Override
    public void publish(DatabaseEnvironmentChanged event) {
        Objects.requireNonNull(event, "数据库环境切换事件不能为空");
        for (DatabaseEnvironmentChangedListener listener : listeners) {
            listener.onDatabaseEnvironmentChanged(event);
        }
    }
}
