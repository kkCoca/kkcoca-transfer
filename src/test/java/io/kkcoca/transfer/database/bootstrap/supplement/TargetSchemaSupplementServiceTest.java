package io.kkcoca.transfer.database.bootstrap.supplement;

import io.kkcoca.transfer.database.bootstrap.supplement.compare.DefaultSchemaComparator;
import io.kkcoca.transfer.database.bootstrap.supplement.execute.LiquibaseSchemaDifferenceApplier;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiff;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaSupplementResult;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.DefaultSchemaNormalizer;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.GbaseSchemaNormalizer;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizerAdapter;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.List;

/**
 * 目标库结构补齐服务测试，使用 SQLite 验证缺字段补齐闭环。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class TargetSchemaSupplementServiceTest {

    /** 源库连接。 */
    private Connection sourceConnection;

    /** 目标库连接。 */
    private Connection targetConnection;

    /** 源库数据源。 */
    private SingleConnectionDataSource sourceDataSource;

    /** 目标库数据源。 */
    private SingleConnectionDataSource targetDataSource;

    /**
     * 初始化测试数据库。
     *
     * @throws Exception 创建数据库连接失败时抛出
     */
    @Before
    public void setUp() throws Exception {
        sourceConnection = DriverManager.getConnection("jdbc:sqlite::memory:");
        targetConnection = DriverManager.getConnection("jdbc:sqlite::memory:");
        sourceDataSource = new SingleConnectionDataSource(sourceConnection, true);
        targetDataSource = new SingleConnectionDataSource(targetConnection, true);
    }

    /**
     * 释放测试数据库连接。
     */
    @After
    public void tearDown() {
        sourceDataSource.destroy();
        targetDataSource.destroy();
    }

    /**
     * 源库存在现场扩展字段而目标库缺少时，应自动补齐字段。
     */
    @Test
    public void supplementShouldAddMissingNullableColumn() {
        JdbcTemplate sourceJdbcTemplate = new JdbcTemplate(sourceDataSource);
        JdbcTemplate targetJdbcTemplate = new JdbcTemplate(targetDataSource);
        sourceJdbcTemplate.execute("create table ORDER_HEADER(ID integer primary key, EXT_FIELD varchar(100))");
        targetJdbcTemplate.execute("create table ORDER_HEADER(ID integer primary key)");
        TargetSchemaSupplementService supplementService = createSupplementService();

        SchemaSupplementResult result = supplementService.supplement(sourceDataSource, targetDataSource, Arrays.asList("ORDER_HEADER"));

        Assert.assertTrue(result.getErrorMessage() + " " + result.getUnsafeDetails(), result.isSuccess());
        Assert.assertEquals(1, result.getExecutedCount());
        Integer count = targetJdbcTemplate.queryForObject(
                "select count(*) from pragma_table_info('ORDER_HEADER') where name = 'EXT_FIELD'", Integer.class);
        Assert.assertEquals(Integer.valueOf(1), count);
    }

    /**
     * 未配置转储表范围时应显式失败，避免装配异常被误判为补齐成功。
     */
    @Test
    public void supplementShouldFailWhenTableNamesEmpty() {
        TargetSchemaSupplementService supplementService = createSupplementService();

        SchemaSupplementResult result = supplementService.supplement(sourceDataSource, targetDataSource, Arrays.<String>asList());

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals("未配置转储业务表范围，无法执行目标库结构补齐", result.getErrorMessage());
    }

    /**
     * 转储表范围只有空白项时应显式失败。
     */
    @Test
    public void supplementShouldFailWhenNormalizedTableNamesEmpty() {
        TargetSchemaSupplementService supplementService = createSupplementService();

        SchemaSupplementResult result = supplementService.supplement(sourceDataSource, targetDataSource, Arrays.asList(" ", ""));

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals("转储业务表范围为空，无法执行目标库结构补齐", result.getErrorMessage());
    }

    /**
     * 创建结构归一化适配器。
     *
     * @return 结构归一化适配器
     */
    private SchemaNormalizerAdapter createSchemaNormalizerAdapter() {
        SchemaNormalizerAdapter adapter = new SchemaNormalizerAdapter();
        adapter.setDefaultNormalizer(new DefaultSchemaNormalizer());
        adapter.register(DatabaseType.GBASE, new GbaseSchemaNormalizer());
        return adapter;
    }

    /**
     * 创建完整依赖的结构补齐服务。
     *
     * @return 结构补齐服务
     */
    private TargetSchemaSupplementService createSupplementService() {
        TargetSchemaSupplementService supplementService = new TargetSchemaSupplementService();
        supplementService.setDatabaseResolver(new DatabaseResolver());
        supplementService.setSchemaNormalizer(createSchemaNormalizerAdapter());
        supplementService.setSchemaComparator(new DefaultSchemaComparator());
        supplementService.setSchemaDifferenceApplier(new LiquibaseSchemaDifferenceApplier() {
            /**
             * 执行 SQLite 测试可执行的安全新增字段 DDL。
             *
             * @param diffs 结构差异列表
             * @param targetDataSource 目标库数据源
             * @param targetDatabaseType 目标库数据库类型
             * @return 执行结果
             */
            @Override
            public SchemaSupplementResult executeDifferences(List<SchemaDiff> diffs, DataSource targetDataSource,
                    DatabaseType targetDatabaseType) {
                // SQLite 是测试库，Liquibase 会生成重建表语句；这里用受控 DDL 验证服务编排闭环。
                return executeDdl(targetDataSource, Arrays.asList("alter table ORDER_HEADER add EXT_FIELD varchar(100)"));
            }
        });
        return supplementService;
    }
}
