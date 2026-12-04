package io.kkcoca.transfer.database.datasource;


import org.junit.Assert;
import org.junit.Test;

/**
 * 数据源 JDBC URL 定制器测试。
 *
 * @author by AI.Coding
 * @date 2026-07-09
 */
public class DataSourceJdbcUrlCustomizerTest {

    /**
     * MySQL URL 未配置 batch 重写参数时应自动补充。
     */
    @Test
    public void customizeShouldAppendRewriteBatchedStatementsForMysqlUrl() {
        String url = DataSourceJdbcUrlCustomizer.customize("jdbc:mysql://localhost:3306/datatransfer");

        Assert.assertEquals("jdbc:mysql://localhost:3306/datatransfer?rewriteBatchedStatements=true", url);
    }

    /**
     * MySQL URL 已有其他参数时应使用 & 追加 batch 重写参数。
     */
    @Test
    public void customizeShouldAppendRewriteBatchedStatementsWithExistingParameters() {
        String url = DataSourceJdbcUrlCustomizer.customize(
                "jdbc:mysql://localhost:3306/datatransfer?useUnicode=true&characterEncoding=UTF-8");

        Assert.assertEquals("jdbc:mysql://localhost:3306/datatransfer?useUnicode=true&characterEncoding=UTF-8"
                + "&rewriteBatchedStatements=true", url);
    }

    /**
     * MySQL URL 参数串以分隔符结尾时不应生成多余分隔符。
     */
    @Test
    public void customizeShouldAppendRewriteBatchedStatementsAfterTrailingSeparator() {
        String url = DataSourceJdbcUrlCustomizer.customize("jdbc:mysql://localhost:3306/datatransfer?useSSL=false&");

        Assert.assertEquals("jdbc:mysql://localhost:3306/datatransfer?useSSL=false&rewriteBatchedStatements=true",
                url);
    }

    /**
     * 用户已显式配置 MySQL batch 重写参数时应尊重原始配置。
     */
    @Test
    public void customizeShouldKeepExistingRewriteBatchedStatementsParameter() {
        String url = "jdbc:mysql://localhost:3306/datatransfer?rewriteBatchedStatements=false&useSSL=false";

        Assert.assertEquals(url, DataSourceJdbcUrlCustomizer.customize(url));
    }

    /**
     * MySQL 参数名大小写不同也应识别为用户已显式配置。
     */
    @Test
    public void customizeShouldDetectRewriteBatchedStatementsCaseInsensitively() {
        String url = "jdbc:mysql://localhost:3306/datatransfer?RewriteBatchedStatements=false";

        Assert.assertEquals(url, DataSourceJdbcUrlCustomizer.customize(url));
    }

    /**
     * PostgreSQL URL 未配置 batch insert 重写参数时应自动补充。
     */
    @Test
    public void customizeShouldAppendRewriteBatchedInsertsForPostgresqlUrl() {
        String url = DataSourceJdbcUrlCustomizer.customize("jdbc:postgresql://localhost:5432/datatransfer");

        Assert.assertEquals("jdbc:postgresql://localhost:5432/datatransfer?reWriteBatchedInserts=true", url);
    }

    /**
     * PostgreSQL URL 已有其他参数时应追加 batch insert 重写参数。
     */
    @Test
    public void customizeShouldAppendRewriteBatchedInsertsWithExistingParameters() {
        String url = DataSourceJdbcUrlCustomizer.customize(
                "jdbc:postgresql://localhost:5432/datatransfer?currentSchema=public");

        Assert.assertEquals("jdbc:postgresql://localhost:5432/datatransfer?currentSchema=public"
                + "&reWriteBatchedInserts=true", url);
    }

    /**
     * 用户已显式配置 PostgreSQL batch insert 重写参数时应尊重原始配置。
     */
    @Test
    public void customizeShouldKeepExistingRewriteBatchedInsertsParameter() {
        String url = "jdbc:postgresql://localhost:5432/datatransfer?reWriteBatchedInserts=false";

        Assert.assertEquals(url, DataSourceJdbcUrlCustomizer.customize(url));
    }

    /**
     * PostgreSQL 参数名大小写不同也应识别为用户已显式配置。
     */
    @Test
    public void customizeShouldDetectRewriteBatchedInsertsCaseInsensitively() {
        String url = "jdbc:postgresql://localhost:5432/datatransfer?RewriteBatchedInserts=false";

        Assert.assertEquals(url, DataSourceJdbcUrlCustomizer.customize(url));
    }

    /**
     * Kingbase URL 未配置 batch insert 重写参数时应自动补充。
     */
    @Test
    public void customizeShouldAppendRewriteBatchedInsertsForKingbaseUrl() {
        String url = DataSourceJdbcUrlCustomizer.customize("jdbc:kingbase8://localhost:54321/datatransfer");

        Assert.assertEquals("jdbc:kingbase8://localhost:54321/datatransfer?reWriteBatchedInserts=true", url);
    }

    /**
     * 用户已显式配置 Kingbase batch insert 重写参数时应尊重原始配置。
     */
    @Test
    public void customizeShouldKeepExistingRewriteBatchedInsertsForKingbaseUrl() {
        String url = "jdbc:kingbase8://localhost:54321/datatransfer?reWriteBatchedInserts=false";

        Assert.assertEquals(url, DataSourceJdbcUrlCustomizer.customize(url));
    }

    /**
     * Vastbase 应保留厂商驱动原生 batchMode，不自动追加 PostgreSQL batch insert 重写参数。
     */
    @Test
    public void customizeShouldKeepVastbaseNativeBatchMode() {
        String url = DataSourceJdbcUrlCustomizer.customize("jdbc:vastbase://localhost:5432/datatransfer");

        Assert.assertEquals("jdbc:vastbase://localhost:5432/datatransfer", url);
    }

    /**
     * HighGo/HGDB 作为 Vastbase 兼容前缀时也应保留厂商原生 batchMode。
     */
    @Test
    public void customizeShouldKeepNativeBatchModeForVastbaseAliases() {
        String highgoUrl = DataSourceJdbcUrlCustomizer.customize("jdbc:highgo://localhost:5866/datatransfer");
        String hgdbUrl = DataSourceJdbcUrlCustomizer.customize("jdbc:hgdb://localhost:5866/datatransfer");

        Assert.assertEquals("jdbc:highgo://localhost:5866/datatransfer", highgoUrl);
        Assert.assertEquals("jdbc:hgdb://localhost:5866/datatransfer", hgdbUrl);
    }

    /**
     * GBase URL 不应自动启用不兼容的 PUT batch 协议。
     */
    @Test
    public void customizeShouldKeepGbaseUrlWithoutUsePut() {
        String url = "jdbc:gbasedbt-sqli://localhost:9088/datatransfer:"
                + "GBASEDBTSERVER=gbase_server";

        Assert.assertEquals(url, DataSourceJdbcUrlCustomizer.customize(url));
    }

    /**
     * 用户显式配置的 GBase 属性应保持不变。
     */
    @Test
    public void customizeShouldKeepExplicitGbaseProperties() {
        String url = "jdbc:gbasedbt-sqli://localhost:9088/datatransfer:"
                + "GBASEDBTSERVER=gbase_server;IFX_USEPUT=0";

        Assert.assertEquals(url, DataSourceJdbcUrlCustomizer.customize(url));
    }

    /**
     * 其他数据库 URL 不应被修改。
     */
    @Test
    public void customizeShouldKeepOtherDatabaseUrl() {
        String url = "jdbc:oracle:thin:@localhost:1521:orcl";

        Assert.assertEquals(url, DataSourceJdbcUrlCustomizer.customize(url));
    }

    /**
     * 暂未确认安全收益的数据库 URL 不应被自动修改。
     */
    @Test
    public void customizeShouldKeepDatabaseUrlWithoutSafeRewriteParameter() {
        String sqlserverUrl = "jdbc:sqlserver://localhost:1433;databaseName=datatransfer";
        String dmUrl = "jdbc:dm://localhost:5236/datatransfer";
        String oscarUrl = "jdbc:oscar://localhost:2003/datatransfer";

        Assert.assertEquals(sqlserverUrl, DataSourceJdbcUrlCustomizer.customize(sqlserverUrl));
        Assert.assertEquals(dmUrl, DataSourceJdbcUrlCustomizer.customize(dmUrl));
        Assert.assertEquals(oscarUrl, DataSourceJdbcUrlCustomizer.customize(oscarUrl));
    }

    /**
     * 无法识别的 URL 保持原样，避免改变原有连接失败语义。
     */
    @Test
    public void customizeShouldKeepUnknownUrl() {
        String url = "jdbc:unknown://localhost/datatransfer";

        Assert.assertEquals(url, DataSourceJdbcUrlCustomizer.customize(url));
    }

    /**
     * 空 URL 保持原样。
     */
    @Test
    public void customizeShouldKeepBlankUrl() {
        Assert.assertNull(DataSourceJdbcUrlCustomizer.customize(null));
        Assert.assertEquals("", DataSourceJdbcUrlCustomizer.customize(""));
    }
}
