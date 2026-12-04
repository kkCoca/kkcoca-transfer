package io.kkcoca.transfer.database.event;

import io.kkcoca.transfer.database.connection.DatabaseEnvironmentIdentity;
import io.kkcoca.transfer.database.connection.DatabaseRole;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/** 数据库运行环境已经完成切换的同步事件。 */
public final class DatabaseEnvironmentChanged {

    /** 数据库环境每次实际变化时递增的顺序版本。 */
    private final long revision;

    /** 切换前的源库、目标库身份。 */
    private final DatabaseEnvironmentIdentity previous;

    /** 切换完成后的源库、目标库身份。 */
    private final DatabaseEnvironmentIdentity current;

    /** 本次变更中连接或结构上下文发生变化、需要失效缓存的数据库角色。 */
    private final Set<DatabaseRole> changedRoles;

    /** 触发环境激活、恢复或清理的业务原因。 */
    private final DatabaseEnvironmentChangeReason reason;

    /**
     * 创建数据库环境切换事件。
     *
     * @param revision 环境变化递增版本
     * @param previous 原数据库环境身份
     * @param current 新数据库环境身份
     * @param changedRoles 连接或结构上下文发生变化的数据库角色
     * @param reason 环境变化原因
     */
    public DatabaseEnvironmentChanged(long revision, DatabaseEnvironmentIdentity previous,
            DatabaseEnvironmentIdentity current, Set<DatabaseRole> changedRoles,
            DatabaseEnvironmentChangeReason reason) {
        this.revision = revision;
        this.previous = Objects.requireNonNull(previous, "原数据库环境身份不能为空");
        this.current = Objects.requireNonNull(current, "新数据库环境身份不能为空");
        this.changedRoles = immutableRoles(changedRoles);
        this.reason = Objects.requireNonNull(reason, "数据库环境变化原因不能为空");
    }

    /** @return 环境变化递增版本 */
    public long getRevision() {
        return revision;
    }

    /** @return 原数据库环境身份 */
    public DatabaseEnvironmentIdentity getPrevious() {
        return previous;
    }

    /** @return 新数据库环境身份 */
    public DatabaseEnvironmentIdentity getCurrent() {
        return current;
    }

    /** @return 需要失效运行期缓存的不可变数据库角色集合 */
    public Set<DatabaseRole> getChangedRoles() {
        return changedRoles;
    }

    /** @return 环境变化原因 */
    public DatabaseEnvironmentChangeReason getReason() {
        return reason;
    }

    /**
     * 防御性复制数据库角色集合，避免事件发布后被调用方修改。
     *
     * @param roles 原始角色集合
     * @return 不可变角色集合
     */
    private Set<DatabaseRole> immutableRoles(Set<DatabaseRole> roles) {
        if (Objects.isNull(roles) || roles.isEmpty()) {
            return Collections.emptySet();
        }
        return Collections.unmodifiableSet(EnumSet.copyOf(roles));
    }
}
