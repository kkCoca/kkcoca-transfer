package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.Arrays;

/** SQL Server、GBase和Oscar不存在时写入SQL测试。 */
public class SqlServerGbaseOscarInsertIfAbsentDialectTest {

    @Test
    public void sqlServerShouldUseLockedValuesMerge() {
        String sql = new SqlServerInsertIfAbsentDialect().buildInsertSql(context());

        Assert.assertEquals("merge into TEST_TABLE with (holdlock) as target"
                + " using (values (:ID,:CONTENT)) as source (ID,CONTENT)"
                + " on target.ID=source.ID when not matched then insert (ID,CONTENT)"
                + " values (source.ID,source.CONTENT);", sql);
    }

    @Test
    public void gbaseShouldUseSystemTableSingleRowMerge() {
        GbaseInsertIfAbsentDialect dialect = new GbaseInsertIfAbsentDialect();

        Assert.assertEquals("merge into TEST_TABLE target using (select :ID as ID,:CONTENT as CONTENT"
                + " from systables where tabid=1) source on (target.ID=source.ID)"
                + " when not matched then insert (ID,CONTENT) values (source.ID,source.CONTENT)",
                dialect.buildInsertSql(context()));
        Assert.assertEquals(100, dialect.resolveBatchSize(5000));
    }

    @Test
    public void oscarShouldUseDualMerge() {
        Assert.assertEquals("merge into TEST_TABLE target using (select :ID as ID,:CONTENT as CONTENT"
                + " from dual) source on (target.ID=source.ID) when not matched then insert"
                + " (ID,CONTENT) values (source.ID,source.CONTENT)",
                new OscarInsertIfAbsentDialect().buildInsertSql(context()));
    }

    private InsertIfAbsentWriteContext context() {
        return new InsertIfAbsentWriteContext(
                TransferObjectDefinition.of("TestObject", "TEST_TABLE", InsertIfAbsentTestRecord.class),
                "insert into TEST_TABLE(ID,CONTENT)values(:ID,:CONTENT)",
                Arrays.asList("ID", "CONTENT"), new SqlParameterSource[0],
                5000, (sql, parameters) -> new int[0]);
    }
}
