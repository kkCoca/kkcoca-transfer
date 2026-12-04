package io.kkcoca.transfer;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** {@link TransferRequest} 应用参数承载测试。 */
class TransferRequestTest {

    @Test
    void shouldCarryFrameworkFieldsAndApplicationParameters() {
        TransferRequest request = new TransferRequest();
        request.setTransferKey("order-target");
        request.setTaskName("历史订单转储");
        request.setBatchSize(200);
        request.parameter("status", "COMPLETED")
                .parameter("tenantId", 1001L);

        assertEquals("order-target", request.getTransferKey());
        assertEquals("历史订单转储", request.getTaskName());
        assertEquals(200, request.getBatchSize());
        assertEquals("COMPLETED", request.parameter("status"));
        assertEquals(1001L, request.parameter("tenantId", Long.class));
        assertNull(request.parameter("missing", String.class));
    }

    @Test
    void shouldTrimParameterNameAndExposeReadOnlyParameters() {
        TransferRequest request = new TransferRequest().parameter(" status ", "COMPLETED");

        assertEquals("COMPLETED", request.parameter("status"));
        Map<String, Object> parameters = request.parameters();
        assertThrows(UnsupportedOperationException.class,
                () -> parameters.put("tenantId", 1001L));
    }

    @Test
    void shouldRejectInvalidParameterNameAndType() {
        TransferRequest request = new TransferRequest().parameter("archiveYears", 2);

        assertThrows(IllegalArgumentException.class,
                () -> request.parameter(" ", 1));
        assertThrows(IllegalArgumentException.class,
                () -> request.parameter("archiveYears", String.class));
        assertThrows(IllegalArgumentException.class,
                () -> request.parameter("archiveYears", null));
    }
}
