package io.kkcoca.transfer.database.connection;

import java.util.Objects;

/** 源库和目标库组成的数据库环境身份。 */
public final class DatabaseEnvironmentIdentity {

    /** 源库连接的不可逆身份指纹。 */
    private final DatabaseIdentity source;

    /** 目标库连接的不可逆身份指纹。 */
    private final DatabaseIdentity target;

    /**
     * 创建数据库环境身份。
     *
     * @param source 源库身份
     * @param target 目标库身份
     */
    public DatabaseEnvironmentIdentity(DatabaseIdentity source, DatabaseIdentity target) {
        this.source = Objects.requireNonNull(source, "源库身份不能为空");
        this.target = Objects.requireNonNull(target, "目标库身份不能为空");
    }

    /**
     * 获取源库身份。
     *
     * @return 源库身份
     */
    public DatabaseIdentity getSource() {
        return source;
    }

    /**
     * 获取目标库身份。
     *
     * @return 目标库身份
     */
    public DatabaseIdentity getTarget() {
        return target;
    }

    /** 判断源库和目标库是否代表同一个运行环境。 */
    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof DatabaseEnvironmentIdentity)) return false;
        DatabaseEnvironmentIdentity that = (DatabaseEnvironmentIdentity) other;
        return Objects.equals(source, that.source) && Objects.equals(target, that.target);
    }

    /** 返回运行环境身份哈希。 */
    @Override
    public int hashCode() {
        return Objects.hash(source, target);
    }
}
