package io.kkcoca.transfer.database.dialect;

import org.junit.Assert;
import org.junit.Test;

import java.sql.Types;

/** 数据库类型运行期推荐值测试。 */
public class DatabaseTypeTest {

    @Test
    public void recommendedInBatchSizeShouldMatchDatabaseCapability() {
        Assert.assertEquals(1000, DatabaseType.ORACLE.getRecommendedInBatchSize());
        Assert.assertEquals(2000, DatabaseType.SQLSERVER.getRecommendedInBatchSize());
        Assert.assertEquals(5000, DatabaseType.MYSQL.getRecommendedInBatchSize());
        Assert.assertEquals(1000, DatabaseType.DM.getRecommendedInBatchSize());
        Assert.assertEquals(5000, DatabaseType.KINGBASE.getRecommendedInBatchSize());
        Assert.assertEquals(5000, DatabaseType.POSTGRESQL.getRecommendedInBatchSize());
        Assert.assertEquals(1000, DatabaseType.OSCAR.getRecommendedInBatchSize());
        Assert.assertEquals(5000, DatabaseType.GBASE.getRecommendedInBatchSize());
        Assert.assertEquals(5000, DatabaseType.VASTBASE.getRecommendedInBatchSize());
        Assert.assertEquals(900, DatabaseType.SQLITE.getRecommendedInBatchSize());
    }
//
//    @Test
//    public void onlyOracleShouldRecommendReaderFetchSize() {
//        for (DatabaseType databaseType : DatabaseType.values()) {
//            int expected = databaseType == DatabaseType.ORACLE ? 500 : -1;
//            Assert.assertEquals(databaseType.name(), expected,
//                    databaseType.getRecommendedReadFetchSize());
//        }
//    }

    @Test
    public void writerJdbcBatchSizeShouldMatchDatabaseCapability() {
        for (DatabaseType databaseType : DatabaseType.values()) {
            int expected = databaseType == DatabaseType.GBASE ? 250 : 5000;
            Assert.assertEquals(databaseType.name(), expected, databaseType.getMaxWriterJdbcBatchSize());
        }
    }

    @Test
    public void lobWriterJdbcBatchSizeShouldMatchDatabaseCapability() {
        for (DatabaseType databaseType : DatabaseType.values()) {
            int expected = databaseType == DatabaseType.GBASE ? 100 : 5000;
            Assert.assertEquals(databaseType.name(), expected,
                    databaseType.getMaxWriterJdbcBatchSize(true));
            Assert.assertEquals(databaseType.name(), databaseType.getMaxWriterJdbcBatchSize(),
                    databaseType.getMaxWriterJdbcBatchSize(false));
        }
    }

    @Test
    public void onlyGbaseShouldProvideSafeInlineClobSql() {
        for (DatabaseType databaseType : DatabaseType.values()) {
            Assert.assertEquals(databaseType.name(), databaseType == DatabaseType.GBASE,
                    databaseType.supportsInlineClobRead());
        }
        Assert.assertEquals(8000, DatabaseType.GBASE.getInlineClobCharacterLimit());
        Assert.assertEquals("substr(CONTENT,1,8000) as CONTENT",
                DatabaseType.GBASE.buildInlineClobProjection("CONTENT"));
        Assert.assertEquals("length(substr(CONTENT,1,8001))",
                DatabaseType.GBASE.buildInlineClobLengthExpression("CONTENT"));
    }

    @Test
    public void clobBindingModeShouldMatchDatabaseCapability() {
        for (DatabaseType databaseType : DatabaseType.values()) {
            JdbcClobBindingMode expected = databaseType == DatabaseType.GBASE
                    ? JdbcClobBindingMode.TYPED_OBJECT : JdbcClobBindingMode.CHARACTER_STREAM;
            Assert.assertEquals(databaseType.name(), expected, databaseType.getClobBindingMode());
        }
    }

    /** 仅 GBase 支持小 CLOB 普通字符串写入。 */
    @Test
    public void onlyGbaseShouldSupportSmallClobStringWrite() {
        for (DatabaseType databaseType : DatabaseType.values()) {
            Assert.assertEquals(databaseType.name(), databaseType == DatabaseType.GBASE,
                    databaseType.supportsSmallClobStringWrite());
        }
        Assert.assertEquals(8000, DatabaseType.GBASE.getSmallClobWriteCharacterLimit());
        Assert.assertEquals("CAST(? AS VARCHAR(32739))",
                DatabaseType.GBASE.buildSmallClobWriteParameterExpression());
    }

    @Test
    public void onlyGbaseShouldProjectSupportedWideVarcharColumns() {
        for (DatabaseType databaseType : DatabaseType.values()) {
            Assert.assertEquals(databaseType.name(), databaseType == DatabaseType.GBASE,
                    databaseType.supportsWideVarcharReadProjection());
        }
        Assert.assertTrue(DatabaseType.GBASE.shouldProjectWideVarchar(Types.VARCHAR, 1024));
        Assert.assertTrue(DatabaseType.GBASE.shouldProjectWideVarchar(Types.VARCHAR, 32739));
        Assert.assertFalse(DatabaseType.GBASE.shouldProjectWideVarchar(Types.VARCHAR, 1023));
        Assert.assertFalse(DatabaseType.GBASE.shouldProjectWideVarchar(Types.CLOB, 1024));
        Assert.assertFalse(DatabaseType.GBASE.shouldProjectWideVarchar(Types.VARCHAR, 32740));
        Assert.assertFalse(DatabaseType.ORACLE.shouldProjectWideVarchar(Types.VARCHAR, 4000));
        Assert.assertEquals("cast(PARAM0 as lvarchar(1024)) as PARAM0",
                DatabaseType.GBASE.buildWideVarcharReadProjection("PARAM0", 1024));
    }
}
