package io.kkcoca.transfer.definition;

import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 数据转储对象定义，由转储对象注解生成并供读写、清理和索引治理统一消费。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public final class TransferObjectDefinition<R extends TransferRecord> {

    private final String objectType;
    private final String tableName;
    private final Class<R> recordClass;
    private final List<TransferObjectFilter> filters;
    private final boolean duplicateKeyAsSuccess;
    private final boolean sharedCleanCountIgnored;
    private final boolean indexLifecycleManaged;
    private final CleanMode cleanMode;
    private final int cleanConcurrency;
    private final boolean cleanByFilterColumn;

    /** 创建转储对象定义。 */
    private TransferObjectDefinition(String objectType, String tableName, Class<R> recordClass,
            List<TransferObjectFilter> filters,
            boolean duplicateKeyAsSuccess, boolean sharedCleanCountIgnored, boolean indexLifecycleManaged,
            CleanMode cleanMode, int cleanConcurrency, boolean cleanByFilterColumn) {
        this.objectType = objectType;
        this.tableName = tableName;
        this.recordClass = recordClass;
        this.filters = copyFilters(filters);
        this.duplicateKeyAsSuccess = duplicateKeyAsSuccess;
        this.sharedCleanCountIgnored = sharedCleanCountIgnored;
        this.indexLifecycleManaged = indexLifecycleManaged;
        this.cleanMode = Objects.isNull(cleanMode) ? CleanMode.INLINE : cleanMode;
        this.cleanConcurrency = cleanConcurrency > 0 ? cleanConcurrency : 1;
        this.cleanByFilterColumn = cleanByFilterColumn;
    }

    /** 从记录类型注解创建转储对象定义。 */
    public static <R extends TransferRecord> TransferObjectDefinition<R> from(Class<R> recordClass) {
        if (Objects.isNull(recordClass)) {
            throw new IllegalArgumentException("转储记录类型不能为空");
        }
        TransferObject syncObject = recordClass.getAnnotation(TransferObject.class);
        if (Objects.isNull(syncObject)) {
            throw new IllegalArgumentException("转储记录缺少@TransferObject注解：" + recordClass.getName());
        }
        validateBasicFields(syncObject.objectType(), syncObject.tableName(), recordClass);
        return new TransferObjectDefinition<R>(syncObject.objectType(), syncObject.tableName(), recordClass,
                toFilters(syncObject.filters()),
                syncObject.duplicateKeyAsSuccess(), syncObject.sharedCleanCountIgnored(),
                syncObject.indexLifecycleManaged(), syncObject.cleanMode(), syncObject.cleanConcurrency(),
                syncObject.cleanByFilterColumn());
    }

    /** 创建最小转储对象定义，保留轻量测试和非注解入口。 */
    public static <R extends TransferRecord> TransferObjectDefinition<R> of(
            String objectType, String tableName, Class<R> recordClass) {
        validateBasicFields(objectType, tableName, recordClass);
        return new TransferObjectDefinition<R>(objectType, tableName, recordClass,
                Collections.<TransferObjectFilter>emptyList(), false, false, false, CleanMode.INLINE, 1, false);
    }

    /** 增加对象固定过滤条件。 */
    public TransferObjectDefinition<R> addFilter(TransferObjectFilter filter) {
        if (Objects.isNull(filter)) {
            throw new IllegalArgumentException("转储过滤条件不能为空");
        }
        List<TransferObjectFilter> newFilters = copyFilters(filters);
        newFilters.add(filter);
        return new TransferObjectDefinition<R>(objectType, tableName, recordClass, newFilters,
                duplicateKeyAsSuccess, sharedCleanCountIgnored, indexLifecycleManaged, cleanMode, cleanConcurrency,
                cleanByFilterColumn);
    }

    /** 重复主键写入视为成功。 */
    public TransferObjectDefinition<R> withDuplicateKeyAsSuccess() {
        return new TransferObjectDefinition<R>(objectType, tableName, recordClass, filters,
                true, sharedCleanCountIgnored, indexLifecycleManaged, cleanMode, cleanConcurrency,
                cleanByFilterColumn);
    }

    /** 共享对象清理忽略删除数量一致校验。 */
    public TransferObjectDefinition<R> withSharedCleanCountIgnored() {
        return new TransferObjectDefinition<R>(objectType, tableName, recordClass, filters,
                duplicateKeyAsSuccess, true, indexLifecycleManaged, cleanMode, cleanConcurrency,
                cleanByFilterColumn);
    }

    /** 声明该转储对象参与索引生命周期治理。 */
    public TransferObjectDefinition<R> withIndexLifecycleManaged() {
        return new TransferObjectDefinition<R>(objectType, tableName, recordClass, filters,
                duplicateKeyAsSuccess, sharedCleanCountIgnored, true, cleanMode, cleanConcurrency,
                cleanByFilterColumn);
    }

    /** 声明该转储对象由 TaskEngine 按表调度清理。 */
    public TransferObjectDefinition<R> withTableScheduledClean() {
        return new TransferObjectDefinition<R>(objectType, tableName, recordClass, filters,
                duplicateKeyAsSuccess, sharedCleanCountIgnored, indexLifecycleManaged,
                CleanMode.TABLE_SCHEDULED, cleanConcurrency, cleanByFilterColumn);
    }

    /** 设置同一物理表允许并行执行的 Clean 分组数。 */
    public TransferObjectDefinition<R> withCleanConcurrency(int cleanConcurrency) {
        return new TransferObjectDefinition<R>(objectType, tableName, recordClass, filters,
                duplicateKeyAsSuccess, sharedCleanCountIgnored, indexLifecycleManaged, cleanMode, cleanConcurrency,
                cleanByFilterColumn);
    }

    /** 将注解过滤条件转换为运行期模型。 */
    private static List<TransferObjectFilter> toFilters(TransferObject.Filter[] filters) {
        List<TransferObjectFilter> result = new ArrayList<TransferObjectFilter>();
        if (Objects.isNull(filters)) {
            return result;
        }
        for (TransferObject.Filter filter : filters) {
            result.add(TransferObjectFilter.of(filter.key(), filter.operator(), filter.value()));
        }
        return result;
    }

    /** 校验转储对象定义基础字段。 */
    private static void validateBasicFields(String objectType, String tableName,
            Class<? extends TransferRecord> recordClass) {
        if (!StringUtils.hasText(objectType)) {
            throw new IllegalArgumentException("转储对象类型不能为空");
        }
        if (!StringUtils.hasText(tableName)) {
            throw new IllegalArgumentException("转储表名不能为空：" + objectType);
        }
        if (Objects.isNull(recordClass)) {
            throw new IllegalArgumentException("转储记录类型不能为空：" + objectType);
        }
    }

    /** 复制过滤条件集合。 */
    private static List<TransferObjectFilter> copyFilters(List<TransferObjectFilter> filters) {
        return CollectionUtils.isEmpty(filters)
                ? new ArrayList<TransferObjectFilter>() : new ArrayList<TransferObjectFilter>(filters);
    }

    public String getObjectType() { return objectType; }
    public String getTableName() { return tableName; }
    public Class<R> getRecordClass() { return recordClass; }
    public List<TransferObjectFilter> getFilters() { return Collections.unmodifiableList(filters); }
    public boolean isDuplicateKeyAsSuccess() { return duplicateKeyAsSuccess; }
    public boolean isSharedCleanCountIgnored() { return sharedCleanCountIgnored; }
    public boolean isIndexLifecycleManaged() { return indexLifecycleManaged; }
    public CleanMode getCleanMode() { return cleanMode; }
    public int getCleanConcurrency() { return cleanConcurrency; }
    public boolean isCleanByFilterColumn() { return cleanByFilterColumn; }
}
