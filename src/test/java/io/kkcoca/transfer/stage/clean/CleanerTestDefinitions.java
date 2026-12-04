package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.definition.TransferObject;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferRecord;

import java.util.Arrays;
import java.util.List;

/** Cleaner 白盒测试使用的中性对象定义。 */
final class CleanerTestDefinitions {

    private CleanerTestDefinitions() {
    }

    static TransferObjectDefinition<RootRecord> root() {
        return TransferObjectDefinition.from(RootRecord.class);
    }

    static TransferObjectDefinition<FilterRecord> affair() {
        return TransferObjectDefinition.from(FilterRecord.class);
    }

    static TransferObjectDefinition<HistoryRecord> history() {
        return TransferObjectDefinition.from(HistoryRecord.class);
    }

    static TransferObjectDefinition<SharedRecord> shared() {
        return TransferObjectDefinition.from(SharedRecord.class);
    }

    static List<TransferObjectDefinition<?>> all() {
        return Arrays.<TransferObjectDefinition<?>>asList(root(), affair(), history(), shared());
    }

    @TransferObject(objectType = "ColSummary", tableName = "COL_SUMMARY")
    static final class RootRecord extends TransferRecord {
    }

    @TransferObject(objectType = "CtpAffair", tableName = "CTP_AFFAIR",
            cleanByFilterColumn = true)
    static final class FilterRecord extends TransferRecord {
    }

    @TransferObject(objectType = "WfWorkitemHistory", tableName = "WF_WORKITEM_HISTORY",
            cleanByFilterColumn = true)
    static final class HistoryRecord extends TransferRecord {
    }

    @TransferObject(objectType = "WfTempleteShadowXml", tableName = "WF_TEMPLETE_SHADOW_XML",
            sharedCleanCountIgnored = true)
    static final class SharedRecord extends TransferRecord {
    }
}
