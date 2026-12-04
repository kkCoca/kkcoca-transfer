package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.Arrays;

/** MySQL、Oracle和达梦不存在时写入SQL测试。 */
public class MysqlOracleDmInsertIfAbsentDialectTest {

    @Test
    public void mysqlShouldUseNoOpDuplicateUpdate() {
        Assert.assertEquals(
                "insert into TEST_TABLE(ID,CONTENT)values(:ID,:CONTENT)"
                        + " on duplicate key update ID=ID",
                new MysqlInsertIfAbsentDialect().buildInsertSql(context()));
    }

    @Test
    public void oracleShouldUseInsertOnlyMerge() {
        Assert.assertEquals(expectedMergeSql(),
                new OracleInsertIfAbsentDialect().buildInsertSql(context()));
    }

    @Test
    public void dmShouldUseInsertOnlyMerge() {
        Assert.assertEquals(expectedMergeSql(),
                new DmInsertIfAbsentDialect().buildInsertSql(context()));
    }

    private String expectedMergeSql() {
        return "merge into TEST_TABLE target using (select :ID as ID,:CONTENT as CONTENT from dual)"
                + " source on (target.ID=source.ID) when not matched then insert (ID,CONTENT)"
                + " values (source.ID,source.CONTENT)";
    }

    private InsertIfAbsentWriteContext context() {
        return new InsertIfAbsentWriteContext(
                TransferObjectDefinition.of("TestObject", "TEST_TABLE", InsertIfAbsentTestRecord.class),
                "insert into TEST_TABLE(ID,CONTENT)values(:ID,:CONTENT)",
                Arrays.asList("ID", "CONTENT"), new SqlParameterSource[0],
                500, (sql, parameters) -> new int[0]);
    }
}
