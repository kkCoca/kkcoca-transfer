package io.kkcoca.transfer.database.bootstrap.supplement.normalize;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.dialect.DatabaseType;

import javax.sql.DataSource;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 数据库结构归一化适配器，统一维护数据库类型到实际归一化器的选择规则。
 *
 * @author by AI.Coding
 * @date 2026-07-08
 */
public class SchemaNormalizerAdapter implements SchemaNormalizer {

    /** 默认结构归一化器，覆盖多数 JDBC metadata 可用数据库。 */
    private SchemaNormalizer defaultNormalizer;

    /** 数据库专项结构归一化器映射。 */
    private final Map<DatabaseType, SchemaNormalizer> specificNormalizers = new EnumMap<DatabaseType, SchemaNormalizer>(DatabaseType.class);

    /**
     * 设置默认结构归一化器。
     *
     * @param defaultNormalizer 默认结构归一化器
     */
    public void setDefaultNormalizer(SchemaNormalizer defaultNormalizer) {
        this.defaultNormalizer = defaultNormalizer;
    }

    /**
     * 注册数据库专项结构归一化器。
     *
     * @param databaseType 数据库类型
     * @param schemaNormalizer 专项结构归一化器
     */
    public void register(DatabaseType databaseType, SchemaNormalizer schemaNormalizer) {
        if (Objects.isNull(databaseType) || Objects.isNull(schemaNormalizer)) {
            return;
        }
        specificNormalizers.put(databaseType, schemaNormalizer);
    }

    /**
     * 按数据库类型选择实际归一化器并执行结构归一化。
     *
     * @param dataSource 数据源
     * @param tableNames 业务表名列表
     * @param databaseType 数据库类型
     * @return 归一化结构
     */
    @Override
    public LogicalSchema normalize(DataSource dataSource, List<String> tableNames, DatabaseType databaseType) {
        return delegateFor(databaseType).normalize(dataSource, tableNames, databaseType);
    }

    /**
     * 根据数据库类型选择实际归一化器。
     *
     * @param databaseType 数据库类型
     * @return 实际结构归一化器
     */
    private SchemaNormalizer delegateFor(DatabaseType databaseType) {
        SchemaNormalizer specificNormalizer = specificNormalizers.get(databaseType);
        if (Objects.nonNull(specificNormalizer)) {
            // 专项归一化器用于处理 JDBC metadata 不可靠的数据库，优先级高于默认实现。
            return specificNormalizer;
        }
        if (Objects.isNull(defaultNormalizer)) {
            throw new IllegalStateException("默认结构归一化器未配置");
        }
        return defaultNormalizer;
    }
}