package io.kkcoca.transfer.test;

import io.kkcoca.transfer.definition.TransferRecord;

/** Engine 测试使用的中性转储记录。 */
public class TestTransferRecord extends TransferRecord {

    public Long getCaseId() {
        Object value = get("CASE_ID");
        return value instanceof Number ? ((Number) value).longValue() : null;
    }

    public void setCaseId(Long caseId) {
        set("CASE_ID", caseId);
    }}
