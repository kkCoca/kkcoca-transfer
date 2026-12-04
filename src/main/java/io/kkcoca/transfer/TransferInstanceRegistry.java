package io.kkcoca.transfer;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 转储定义索引，在引擎装配阶段校验并按唯一标识保存 {@link TransferInstance}。
 *
 * @author by AI.Coding
 * @date 2026-08-21
 */
public final class TransferInstanceRegistry {

    private final Map<String, TransferInstance<?>> instances;
    private final List<TransferObjectDefinition<?>> definitions;

    /** 创建并校验转储定义索引。 */
    public TransferInstanceRegistry(List<TransferInstance<?>> transferInstances) {
        Map<String, TransferInstance<?>> indexed = new LinkedHashMap<String, TransferInstance<?>>();
        if (transferInstances != null) {
            for (TransferInstance<?> instance : transferInstances) {
                register(indexed, instance);
            }
        }
        this.instances = Collections.unmodifiableMap(indexed);
        this.definitions = collectDefinitions(indexed);
    }

    /** 按唯一标识查找转储定义。 */
    public TransferInstance<?> find(String transferKey) {
        return StringUtils.hasText(transferKey) ? instances.get(transferKey.trim()) : null;
    }

    /** 获取只读定义索引。 */
    public Map<String, TransferInstance<?>> instances() {
        return instances;
    }

    /**
     * 获取全部转储定义实际引用的对象定义，按定义和关系声明顺序去重。
     *
     * <p>Cleaner、数据库初始化和索引治理必须消费该统一目录，避免要求用户在
     * {@link TransferInstance} 之外重复注册对象定义。</p>
     */
    public List<TransferObjectDefinition<?>> definitions() {
        return definitions;
    }

    /** 创建只读对象定义目录并在装配阶段拒绝冲突。 */
    private List<TransferObjectDefinition<?>> collectDefinitions(Map<String, TransferInstance<?>> indexed) {
        Map<String, TransferObjectDefinition<?>> collected =
                new LinkedHashMap<String, TransferObjectDefinition<?>>();
        for (TransferInstance<?> instance : indexed.values()) {
            collectDefinitions(instance.definitionRelation(), collected);
        }
        return Collections.unmodifiableList(new ArrayList<TransferObjectDefinition<?>>(collected.values()));
    }

    /** 深度优先收集关系树中的对象定义；递归边只引用祖先，不重复创建节点。 */
    private void collectDefinitions(TransferObjectRelation<?, ?> relation,
            Map<String, TransferObjectDefinition<?>> definitions) {
        TransferObjectDefinition<?> definition = relation.definition();
        TransferObjectDefinition<?> existing = definitions.putIfAbsent(definition.getObjectType(), definition);
        if (existing != null && !sameDefinition(existing, definition)) {
            throw new IllegalStateException("同一对象类型存在冲突定义：" + definition.getObjectType());
        }
        for (TransferObjectRelation.ChildRelation child : relation.childRelations()) {
            collectDefinitions(child.relation(), definitions);
        }
    }

    /** 对象类型相同时，全部运行期语义也必须一致。 */
    private boolean sameDefinition(TransferObjectDefinition<?> left, TransferObjectDefinition<?> right) {
        return Objects.equals(left.getTableName(), right.getTableName())
                && Objects.equals(left.getRecordClass(), right.getRecordClass())
                && Objects.equals(left.getFilters(), right.getFilters())
                && left.isDuplicateKeyAsSuccess() == right.isDuplicateKeyAsSuccess()
                && left.isSharedCleanCountIgnored() == right.isSharedCleanCountIgnored()
                && left.isIndexLifecycleManaged() == right.isIndexLifecycleManaged()
                && Objects.equals(left.getCleanMode(), right.getCleanMode())
                && left.getCleanConcurrency() == right.getCleanConcurrency()
                && left.isCleanByFilterColumn() == right.isCleanByFilterColumn();
    }

    private void register(Map<String, TransferInstance<?>> indexed, TransferInstance<?> instance) {
        if (instance == null) {
            throw new IllegalStateException("转储定义不能为空");
        }
        String key = instance.key();
        if (!StringUtils.hasText(key)) {
            throw new IllegalStateException("转储定义key不能为空");
        }
        if (!key.equals(key.trim())) {
            throw new IllegalStateException("转储定义key不能包含首尾空格，transferKey=" + key);
        }
        validateDefinition(instance, key);
        if (indexed.containsKey(key)) {
            throw new IllegalStateException("转储定义key重复，transferKey=" + key);
        }
        indexed.put(key, instance);
    }

    private void validateDefinition(TransferInstance<?> instance, String key) {
        TransferObjectDefinition<?> rootDefinition = instance.rootDefinition();
        if (rootDefinition == null) {
            throw new IllegalStateException("主对象定义不能为空，transferKey=" + key);
        }
        TransferObjectRelation<?, ?> relation = instance.definitionRelation();
        if (relation == null) {
            throw new IllegalStateException("完整对象关系不能为空，transferKey=" + key);
        }
        if (!Objects.equals(rootDefinition.getObjectType(), relation.definition().getObjectType())) {
            throw new IllegalStateException("对象关系根节点与主对象定义不一致，transferKey=" + key);
        }
        if (!sameDefinition(rootDefinition, relation.definition())) {
            throw new IllegalStateException("对象关系根节点与主对象定义语义不一致，transferKey=" + key);
        }
        validateCleanPolicies(key, relation, new LinkedHashMap<String, Boolean>());
    }

    /** 同一任务内同一对象类型必须使用一致的清理策略，避免执行顺序决定删除行为。 */
    private void validateCleanPolicies(String key, TransferObjectRelation<?, ?> relation,
            Map<String, Boolean> cleanPolicies) {
        String objectType = relation.definition().getObjectType();
        boolean cleanSkipped = relation.cleanSkipped();
        Boolean existing = cleanPolicies.putIfAbsent(objectType, Boolean.valueOf(cleanSkipped));
        if (existing != null && existing.booleanValue() != cleanSkipped) {
            throw new IllegalStateException("同一转储定义中的对象存在冲突清理策略，transferKey="
                    + key + ", objectType=" + objectType);
        }
        for (TransferObjectRelation.ChildRelation child : relation.childRelations()) {
            validateCleanPolicies(key, child.relation(), cleanPolicies);
        }
    }
}
