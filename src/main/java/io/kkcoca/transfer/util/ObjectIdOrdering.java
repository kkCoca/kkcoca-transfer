package io.kkcoca.transfer.util;

import io.kkcoca.transfer.definition.TransferRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 业务对象 Long ID 排序工具，统一 Writer 写入顺序和 item 账本编码顺序。
 *
 * <p>所有方法均在副本上排序，不修改 Reader 返回的原始集合；排序保留重复 ID，
 * 并使用 Long 有符号数值顺序兼容 UUID Long 的负数值。
 */
public final class ObjectIdOrdering {

    /** 实体主键数值比较器。 */
    private static final Comparator<TransferRecord> RECORD_ID_COMPARATOR = new Comparator<TransferRecord>() {
        @Override
        public int compare(TransferRecord left, TransferRecord right) {
            return Long.compare(requiredRecordId(left), requiredRecordId(right));
        }
    };

    private ObjectIdOrdering() {
    }

    /**
     * 复制实体集合并按业务主键升序排序。
     *
     * @param records 待读取实体集合
     * @return 有序实体副本
     */
    public static List<TransferRecord> sortedRecordsCopy(List<? extends TransferRecord> records) {
        List<TransferRecord> orderedRecords = new ArrayList<TransferRecord>();
        if (Objects.isNull(records) || records.isEmpty()) {
            return orderedRecords;
        }
        for (TransferRecord record : records) {
            requiredRecordId(record);
            orderedRecords.add(record);
        }
        Collections.sort(orderedRecords, RECORD_ID_COMPARATOR);
        return orderedRecords;
    }

    /**
     * 复制对象 ID 集合、按数值升序排序并编码为逗号分隔文本。
     *
     * @param objectIds 对象 ID 集合
     * @return 有序对象 ID 文本
     */
    public static String encodeSortedIds(List<Long> objectIds) {
        if (Objects.isNull(objectIds) || objectIds.isEmpty()) {
            return "";
        }
        List<Long> orderedIds = new ArrayList<Long>(objectIds.size());
        for (Long objectId : objectIds) {
            if (Objects.isNull(objectId)) {
                throw new IllegalArgumentException("对象ID不能为空");
            }
            orderedIds.add(objectId);
        }
        Collections.sort(orderedIds);
        StringBuilder encoded = new StringBuilder(orderedIds.size() * 20);
        for (Long objectId : orderedIds) {
            if (encoded.length() > 0) {
                encoded.append(',');
            }
            encoded.append(objectId.longValue());
        }
        return encoded.toString();
    }

    /** 获取实体非空业务主键。 */
    private static long requiredRecordId(TransferRecord record) {
        if (Objects.isNull(record) || Objects.isNull(record.getId())) {
            throw new IllegalArgumentException("写入记录ID不能为空");
        }
        return record.getId().longValue();
    }
}
