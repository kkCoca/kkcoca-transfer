package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferRecord;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Collections;
import java.util.LinkedHashSet;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** JDBC 连接中断必须转换为可由批次状态机落账的 Reader 失败。 */
class DefaultSyncReaderConnectionFailureTest {

    @Test
    void shouldReturnFailureWhenSourceConnectionIsUnavailable() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("connection lost"));
        TransferObjectDefinition definition = TransferObjectDefinition.of(
                "Root", "ROOT_OBJECT", RootEntity.class);
        DefaultSyncReader reader = new DefaultSyncReader(dataSource);

        SyncReadResult result = reader.read(SyncReadRequest.of(definition,
                SyncRequest.of(2001L, 1001L, "id",
                        new LinkedHashSet<Long>(Collections.singletonList(1L)))));

        assertTrue(result.hasFailure());
        assertTrue(result.getFailReason().contains("Root"));
    }

    private static final class RootEntity extends TransferRecord {
    }
}
