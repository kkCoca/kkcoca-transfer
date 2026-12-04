package io.kkcoca.transfer.database.dialect;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * 数据库方言脚本路径定义。
 *
 * @author by AI.Coding
 * @date 2026-06-11
 */
public interface DatabaseDialect {

    /**
     * 获取该方言绑定的数据库类型。
     *
     * @return 数据库类型
     */
    DatabaseType getType();

    /**
     * 获取控制表初始化脚本路径。
     *
     * @return classpath 下的控制表脚本路径
     */
    String getControlScriptPath();

    /**
     * 获取目标库初始化脚本路径（建表+索引合并）。
     *
     * @return classpath 下的目标库初始化脚本路径
     */
    String getTargetInitScriptPath();

    /**
     * 获取目标库升级脚本路径。
     *
     * @param namespace 升级脚本命名空间
     * @return classpath 下的目标库升级脚本路径
     */
    String getTargetUpgradeScriptPath(String namespace);

    /**
     * 判断当前连接数据库中是否存在指定表。
     *
     * @param connection 当前数据库连接
     * @param tableName 表名
     * @return true 表示表存在
     * @throws SQLException 元数据读取失败
     */
    boolean tableExists(Connection connection, String tableName) throws SQLException;

    /**
     * 判断当前连接数据库中是否存在指定索引。
     *
     * @param connection 当前数据库连接
     * @param tableName 表名
     * @param indexName 索引名
     * @return true 表示索引存在
     * @throws SQLException 元数据读取失败
     */
    boolean indexExists(Connection connection, String tableName, String indexName) throws SQLException;

    /**
     * 获取 JDBC metadata 应限定的当前 schema。
     *
     * @param connection 当前数据库连接
     * @return schema；无需限定时返回 null
     * @throws SQLException schema读取失败
     */
    String getMetadataSchema(Connection connection) throws SQLException;

    /**
     * 生成索引存在性查询 SQL。
     *
     * @param tableName 表名
     * @param indexName 索引名
     * @return 存在性查询 SQL
     */
    String indexExistsSql(String tableName, String indexName);

    /**
     * 生成索引生命周期删除 SQL。
     *
     * @param tableName 表名
     * @param indexName 索引名
     * @return 删除索引 SQL
     */
    String dropIndexSql(String tableName, String indexName);

    /**
     * 生成索引生命周期创建 SQL。
     *
     * @param tableName 表名
     * @param indexName 索引名
     * @param unique 是否唯一索引
     * @param columns 索引字段
     * @return 创建索引 SQL
     */
    String createIndexSql(String tableName, String indexName, boolean unique, List<String> columns);
    /**
     * 判断索引是否支持生命周期治理。
     *
     * @param unique 是否唯一索引
     * @param columns 索引字段
     * @return true 表示支持 prepare 删除和 restore 重建
     */
    boolean supportsIndexControl(boolean unique, List<String> columns);

}
