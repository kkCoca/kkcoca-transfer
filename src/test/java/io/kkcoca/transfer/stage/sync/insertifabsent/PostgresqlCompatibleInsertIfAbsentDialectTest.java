package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import org.junit.Assert;
import org.junit.Test;

import java.util.Collections;

/** PostgreSQL兼容数据库不存在时写入SQL测试。 */
public class PostgresqlCompatibleInsertIfAbsentDialectTest {

    @Test
    public void kingbaseShouldUseOnConflict() {
        Assert.assertEquals(expectedSql(),
                new KingbaseInsertIfAbsentDialect().buildInsertSql(context()));
    }

    @Test
    public void vastbaseShouldUseOnConflict() {
        Assert.assertEquals(expectedSql(),
                new VastbaseInsertIfAbsentDialect().buildInsertSql(context()));
    }

    private String expectedSql() {
        return "insert into TEST_TABLE(ID)values(:ID) on conflict (ID) do nothing";
    }

    private InsertIfAbsentWriteContext context() {
        return new InsertIfAbsentWriteContext(
                TransferObjectDefinition.of("TestObject", "TEST_TABLE", InsertIfAbsentTestRecord.class),
                "insert into TEST_TABLE(ID)values(:ID)",
                Collections.singletonList("ID"),
                new org.springframework.jdbc.core.namedparam.SqlParameterSource[0],
                500, (sql, parameters) -> new int[0]);
    }
}
