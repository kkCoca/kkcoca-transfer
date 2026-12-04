package io.kkcoca.transfer.database.bootstrap.supplement.normalize;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.Assert;
import org.junit.Test;

import javax.sql.DataSource;
import java.util.Collections;
import java.util.List;

/**
 * 结构归一化适配器测试，验证数据库类型到归一化器的统一选择规则。
 *
 * @author by AI.Coding
 * @date 2026-07-08
 */
public class SchemaNormalizerAdapterTest {

    /**
     * 未注册专项归一化器时应委托默认归一化器执行。
     */
    @Test
    public void normalizeShouldDelegateToDefaultNormalizerWhenSpecificNotRegistered() {
        LogicalSchema defaultSchema = new LogicalSchema();
        SchemaNormalizerAdapter adapter = new SchemaNormalizerAdapter();
        adapter.setDefaultNormalizer(new FixedSchemaNormalizer(defaultSchema));

        LogicalSchema actual = adapter.normalize(null, Collections.<String>emptyList(), DatabaseType.MYSQL);

        Assert.assertSame(defaultSchema, actual);
    }

    /**
     * 已注册数据库专项归一化器时应优先委托专项实现执行。
     */
    @Test
    public void normalizeShouldDelegateToSpecificNormalizerWhenRegistered() {
        LogicalSchema defaultSchema = new LogicalSchema();
        LogicalSchema gbaseSchema = new LogicalSchema();
        SchemaNormalizerAdapter adapter = new SchemaNormalizerAdapter();
        adapter.setDefaultNormalizer(new FixedSchemaNormalizer(defaultSchema));
        adapter.register(DatabaseType.GBASE, new FixedSchemaNormalizer(gbaseSchema));

        LogicalSchema actual = adapter.normalize(null, Collections.<String>emptyList(), DatabaseType.GBASE);

        Assert.assertSame(gbaseSchema, actual);
    }

    /**
     * 无默认归一化器且无专项匹配时应显式失败，避免调用方误用空依赖。
     */
    @Test(expected = IllegalStateException.class)
    public void normalizeShouldFailWhenDefaultNormalizerMissing() {
        SchemaNormalizerAdapter adapter = new SchemaNormalizerAdapter();

        adapter.normalize(null, Collections.<String>emptyList(), DatabaseType.MYSQL);
    }

    /**
     * 固定返回指定结构的测试归一化器。
     */
    private static class FixedSchemaNormalizer implements SchemaNormalizer {

        /** 固定返回的逻辑结构。 */
        private final LogicalSchema schema;

        /**
         * 创建固定结构归一化器。
         *
         * @param schema 固定返回的逻辑结构
         */
        private FixedSchemaNormalizer(LogicalSchema schema) {
            this.schema = schema;
        }

        /**
         * 返回预设逻辑结构。
         *
         * @param dataSource 数据源
         * @param tableNames 业务表名列表
         * @param databaseType 数据库类型
         * @return 预设逻辑结构
         */
        @Override
        public LogicalSchema normalize(DataSource dataSource, List<String> tableNames, DatabaseType databaseType) {
            return schema;
        }
    }
}