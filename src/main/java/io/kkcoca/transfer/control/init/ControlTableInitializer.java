package io.kkcoca.transfer.control.init;

import io.kkcoca.transfer.control.exception.ControlException;
import io.kkcoca.transfer.database.dialect.DatabaseDialect;
import io.kkcoca.transfer.database.dialect.DatabaseDialects;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.util.StreamUtils;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 数据转储源库控制表显式初始化器。
 *
 * <p>建表时通过 JDBC metadata 检测表/索引是否已存在，只在不存在时执行 CREATE 语句，
 * 兼容已部署环境中控制表已存在的场景。控制表结构升级由独立升级流程负责，初始化器不执行 ALTER。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public class ControlTableInitializer {

    /** 源库数据源。 */
    private DataSource sourceDataSource;

    /** 数据库类型解析器。 */
    private final DatabaseResolver databaseResolver = new DatabaseResolver();

    /** CREATE TABLE 语句提取表名的正则。 */
    private static final Pattern CREATE_TABLE_PATTERN =
            Pattern.compile("CREATE\\s+TABLE\\s+(\\w+)", Pattern.CASE_INSENSITIVE);

    /** CREATE INDEX 语句提取索引名和表名的正则。 */
    private static final Pattern CREATE_INDEX_PATTERN =
            Pattern.compile("CREATE\\s+INDEX\\s+(\\w+)\\s+ON\\s+(\\w+)", Pattern.CASE_INSENSITIVE);

    /**
     * 设置源库数据源。
     *
     * @param sourceDataSource 源库数据源
     */
    public void setSourceDataSource(DataSource sourceDataSource) {
        this.sourceDataSource = sourceDataSource;
    }

    /**
     * 显式初始化源库控制表。
     *
     * <p>通过 JDBC metadata 检测每张控制表和索引是否已存在，已存在时跳过对应 CREATE 语句，
     * 不存在时执行。该入口只负责首次建表和缺失索引补齐，不承担控制表结构升级。
     */
    public void initializeSourceControlTables() {
        try {
            DatabaseType databaseType = resolveDatabaseType();
            DatabaseDialect dialect = DatabaseDialects.getControlTableRuntimeDialect(databaseType);
            Resource controlScript = resolveControlScript(dialect);

            // 逐条检测+执行建表和建索引语句
            executeSqlWithIfExistsCheck(sourceDataSource, controlScript, dialect);

        } catch (Exception e) {
            throw new ControlException("初始化数据转储源库控制表失败", e);
        }
    }

    /**
     * 拆分 SQL 脚本为独立语句，逐条检测表/索引是否已存在后按需执行。
     *
     * @param dataSource 数据源
     * @param scriptResource SQL 脚本资源
     * @param dialect 数据库方言
     */
    private void executeSqlWithIfExistsCheck(DataSource dataSource, Resource scriptResource,
            DatabaseDialect dialect) {
        // 读取 SQL 脚本内容并拆分为独立语句
        String scriptContent = readScriptContent(scriptResource);
        List<String> statements = splitScript(scriptContent);

        try (Connection connection = dataSource.getConnection()) {
            for (String sql : statements) {
                String trimmedSql = sql.trim();
                // 跳过空语句和注释
                if (trimmedSql.isEmpty() || trimmedSql.startsWith("--") || trimmedSql.startsWith("/*")) {
                    continue;
                }

                // CREATE TABLE 检测
                Matcher tableMatcher = CREATE_TABLE_PATTERN.matcher(trimmedSql);
                if (tableMatcher.find()) {
                    String tableName = tableMatcher.group(1).toUpperCase();
                    if (dialect.tableExists(connection, tableName)) {
                        continue;
                    }
                }

                // CREATE INDEX 检测
                Matcher indexMatcher = CREATE_INDEX_PATTERN.matcher(trimmedSql);
                if (indexMatcher.find()) {
                    String indexName = indexMatcher.group(1).toUpperCase();
                    String tableName = indexMatcher.group(2).toUpperCase();
                    if (dialect.indexExists(connection, tableName, indexName)) {
                        continue;
                    }
                }

                // 执行 SQL
                try (Statement statement = connection.createStatement()) {
                    statement.execute(trimmedSql);
                }
            }
        } catch (Exception e) {
            throw new ControlException("执行控制表初始化 SQL 失败", e);
        }
    }

    /**
     * 从 CREATE TABLE 语句提取表名。
     *
     * @param sql SQL 语句
     * @return 表名，无匹配时返回 null
     */
    String extractTableNameFromCreateTable(String sql) {
        Matcher matcher = CREATE_TABLE_PATTERN.matcher(sql.trim());
        if (matcher.find()) {
            return matcher.group(1);
        }
        return null;
    }

    /**
     * 从 CREATE INDEX 语句提取索引名和表名。
     *
     * @param sql SQL 语句
     * @return 数组 [indexName, tableName]，无匹配时返回 null
     */
    String[] extractIndexNameFromCreateIndex(String sql) {
        Matcher matcher = CREATE_INDEX_PATTERN.matcher(sql.trim());
        if (matcher.find()) {
            return new String[]{matcher.group(1), matcher.group(2)};
        }
        return null;
    }

    /**
     * 解析当前源库对应的控制表脚本。
     *
     * @param dialect 数据库方言
     * @return 控制表脚本资源
     */
    private Resource resolveControlScript(DatabaseDialect dialect) {
        return new ClassPathResource(dialect.getControlScriptPath());
    }

    /**
     * 解析源库数据库类型名称。
     *
     * @return 数据库类型名称（如 MYSQL、ORACLE、SQLSERVER）
     */
    private DatabaseType resolveDatabaseType() {
        return databaseResolver.resolve(sourceDataSource);
    }

    /**
     * 读取 SQL 脚本内容。
     *
     * @param resource 脚本资源
     * @return 脚本文本内容
     */
    private String readScriptContent(Resource resource) {
        try {
            // Java 8 兼容：使用 StreamUtils 读取 InputStream 为字符串
            return StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new ControlException("读取控制表脚本内容失败", e);
        }
    }

    /**
     * 拆分 SQL 脚本为独立语句。
     *
     * <p>使用 Spring ScriptUtils 的标准拆分逻辑，兼容注释和多行语句。
     *
     * @param scriptContent SQL 脚本文本
     * @return 独立语句列表
     */
    private List<String> splitScript(String scriptContent) {
        List<String> statements = new ArrayList<>();
        // Spring ScriptUtils 标准拆分：以分号分隔，自动跳过注释
        ScriptUtils.splitSqlScript(scriptContent, ';', statements);
        return statements;
    }
}
