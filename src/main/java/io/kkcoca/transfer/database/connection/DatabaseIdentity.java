package io.kkcoca.transfer.database.connection;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * 数据库连接身份。
 *
 * <p>身份只保存不可逆指纹，既可用于判断数据库环境是否变化，也避免连接信息进入事件和日志。</p>
 */
public final class DatabaseIdentity {

    /** 未配置数据库端点的稳定身份，避免事件模型传播 null。 */
    private static final DatabaseIdentity UNCONFIGURED = new DatabaseIdentity("UNCONFIGURED");

    /** 由驱动、JDBC URL 和用户名生成且不可还原连接信息的 SHA-256 指纹。 */
    private final String fingerprint;

    /**
     * 创建数据库身份，仅允许通过连接配置计算。
     *
     * @param fingerprint 不可逆连接指纹
     */
    private DatabaseIdentity(String fingerprint) {
        this.fingerprint = fingerprint;
    }

    /**
     * 根据非敏感连接属性计算数据库身份。
     *
     * @param configuration 数据库连接配置
     * @return 数据库连接身份
     */
    public static DatabaseIdentity from(DatabaseConnectionConfiguration configuration) {
        if (Objects.isNull(configuration)) {
            return UNCONFIGURED;
        }
        String identitySource = value(configuration.getDriverClassName()) + '\n'
                + value(configuration.getJdbcUrl()) + '\n'
                + value(configuration.getUsername());
        return new DatabaseIdentity(sha256(identitySource));
    }

    /**
     * 归一化参与指纹计算的连接属性。
     *
     * @param value 原始属性
     * @return 去除首尾空白后的属性值
     */
    private static String value(String value) {
        return Objects.isNull(value) ? "" : value.trim();
    }

    /**
     * 计算连接身份的 SHA-256 指纹。
     *
     * @param value 待计算内容
     * @return 十六进制指纹
     */
    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder fingerprint = new StringBuilder(bytes.length * 2);
            for (byte current : bytes) {
                fingerprint.append(String.format("%02x", current & 0xff));
            }
            return fingerprint.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前JDK不支持SHA-256数据库身份计算", e);
        }
    }

    /** 比较两个数据库连接指纹是否一致。 */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof DatabaseIdentity)) {
            return false;
        }
        DatabaseIdentity identity = (DatabaseIdentity) other;
        return Objects.equals(fingerprint, identity.fingerprint);
    }

    /** 返回数据库连接指纹的哈希值。 */
    @Override
    public int hashCode() {
        return Objects.hash(fingerprint);
    }

    /**
     * 返回用于诊断的短指纹，不输出原始连接信息。
     *
     * @return 最长十二位短指纹
     */
    @Override
    public String toString() {
        return fingerprint.substring(0, Math.min(12, fingerprint.length()));
    }
}
