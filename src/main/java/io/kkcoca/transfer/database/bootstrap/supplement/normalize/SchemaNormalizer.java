package io.kkcoca.transfer.database.bootstrap.supplement.normalize;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.dialect.DatabaseType;

import javax.sql.DataSource;
import java.util.List;

/**
 * 数据库结构归一化接口，负责把真实库元数据转换为逻辑结构。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public interface SchemaNormalizer {

    /**
     * 归一化指定业务表结构。
     *
     * @param dataSource 数据源
     * @param tableNames 业务表名列表
     * @param databaseType 数据库类型
     * @return 归一化结构
     */
    LogicalSchema normalize(DataSource dataSource, List<String> tableNames, DatabaseType databaseType);
}
