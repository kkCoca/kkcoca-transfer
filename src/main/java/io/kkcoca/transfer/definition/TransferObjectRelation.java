package io.kkcoca.transfer.definition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * 基于 {@link TransferObjectDefinition} 的对象关联定义。
 *
 * <p>该类型同时承担转储定义的链式构建入口。{@link #children(TransferObjectDefinition, Function, String)}
 * 创建并进入一个新的子对象节点，{@link #end()} 返回父对象节点，{@link #recursive(TransferObjectDefinition,
 * Function, String)} 建立当前节点到当前路径中父级对象的递归引用。</p>
 *
 * <p>它表达的是主对象关系树和受约束的父级递归，不是通用图编排模型。</p>
 *
 * @author by AI.Coding
 * @date 2026-08-21
 */
public final class TransferObjectRelation<R extends TransferRecord, P> {

    /** 当前对象定义。 */
    private final TransferObjectDefinition<R> definition;
    /** 当前节点的父节点，根节点为空。 */
    private final P parent;
    /** 当前节点的直接子对象关系。 */
    private final List<ChildRelation> childRelations = new ArrayList<ChildRelation>();
    /** 当前节点的递归关系。 */
    private final List<RecursiveRelation> recursiveRelations = new ArrayList<RecursiveRelation>();
    /** 当前关系节点是否排除源端清理。 */
    private boolean cleanSkipped;

    private TransferObjectRelation(TransferObjectDefinition<R> definition, P parent) {
        if (Objects.isNull(definition)) {
            throw new IllegalArgumentException("关联对象定义不能为空");
        }
        this.definition = definition;
        this.parent = parent;
    }

    /**
     * 创建一个根对象关联定义。
     *
     * @param definition 根对象定义
     * @return 根对象关联定义
     */
    public static <R extends TransferRecord> TransferObjectRelation<R, Void> relation(
            TransferObjectDefinition<R> definition) {
        return new TransferObjectRelation<R, Void>(definition, null);
    }

    /**
     * 绑定当前对象的一个子对象，并将链式游标移动到子对象。
     *
     * @param childDefinition 子对象定义
     * @param parentValueResolver 从当前父对象读取关联值
     * @param childFilterColumn 子对象过滤列名
     * @param <C> 子对象类型
     * @return 新建的子对象关联节点
     */
    public <C extends TransferRecord> TransferObjectRelation<C, TransferObjectRelation<R, P>> children(
            TransferObjectDefinition<C> childDefinition,
            Function<? super R, ?> parentValueResolver,
            String childFilterColumn) {
        validateResolver(parentValueResolver, "子对象关联值解析器");
        validateFilterColumn(childFilterColumn);
        if (sameDefinition(definition, childDefinition) || containsAncestor(childDefinition)) {
            throw new IllegalArgumentException("父级对象必须使用recursive定义："
                    + childDefinition.getObjectType());
        }
        TransferObjectRelation<C, TransferObjectRelation<R, P>> child =
                new TransferObjectRelation<C, TransferObjectRelation<R, P>>(childDefinition, this);
        childRelations.add(new ChildRelation(
                child, normalizeResolver(parentValueResolver), childFilterColumn.trim()));
        return child;
    }

    /**
     * 将当前对象关联到当前路径中已经出现的父级对象。
     *
     * <p>递归不会创建新的对象节点，也不会改变当前链式游标。</p>
     *
     * @param ancestorDefinition 当前路径中的父级对象定义
     * @param currentValueResolver 从当前对象读取递归关联值
     * @param ancestorFilterColumn 父级对象过滤列名
     * @param <A> 父级对象类型
     * @return 当前对象关联节点
     */
    public <A extends TransferRecord> TransferObjectRelation<R, P> recursive(
            TransferObjectDefinition<A> ancestorDefinition,
            Function<? super R, ?> currentValueResolver,
            String ancestorFilterColumn) {
        validateResolver(currentValueResolver, "递归关联值解析器");
        validateFilterColumn(ancestorFilterColumn);
        if (!containsAncestor(ancestorDefinition)) {
            throw new IllegalArgumentException("递归目标必须是当前路径中的父级对象："
                    + resolveObjectType(ancestorDefinition));
        }
        recursiveRelations.add(new RecursiveRelation(
                ancestorDefinition, normalizeResolver(currentValueResolver), ancestorFilterColumn.trim()));
        return this;
    }

    /**
     * 声明当前关系节点对应的对象不参与源端清理。
     *
     * <p>该设置只作用于当前节点，不向子节点传播。TransferInstance 未开启 Cleaner 时，
     * 全部节点无论是否调用本方法都不会清理。</p>
     *
     * @return 当前关系节点
     */
    public TransferObjectRelation<R, P> skipClean() {
        this.cleanSkipped = true;
        return this;
    }

    /**
     * 结束当前节点定义并返回父节点。
     *
     * @return 父节点
     */
    public P end() {
        if (Objects.isNull(parent)) {
            throw new IllegalStateException("根对象关联定义不能调用end()");
        }
        return parent;
    }

    /** 获取当前节点对象定义。 */
    public TransferObjectDefinition<R> definition() {
        return definition;
    }

    /** 获取当前节点的直接子对象关系。 */
    public List<ChildRelation> childRelations() {
        return Collections.unmodifiableList(childRelations);
    }

    /** 获取当前节点的递归关系。 */
    public List<RecursiveRelation> recursiveRelations() {
        return Collections.unmodifiableList(recursiveRelations);
    }

    /** 判断当前关系节点是否排除源端清理。 */
    public boolean cleanSkipped() {
        return cleanSkipped;
    }

    /** 判断对象定义是否出现在当前节点的父级路径中。 */
    private boolean containsAncestor(TransferObjectDefinition<?> candidate) {
        if (Objects.isNull(candidate)) {
            return false;
        }
        TransferObjectRelation<?, ?> current = parentRelation();
        while (!Objects.isNull(current)) {
            if (sameDefinition(current.definition, candidate)) {
                return true;
            }
            current = current.parentRelation();
        }
        return false;
    }

    /** 判断两个对象定义是否表示同一逻辑对象。 */
    private boolean sameDefinition(TransferObjectDefinition<?> left, TransferObjectDefinition<?> right) {
        if (left == right) {
            return true;
        }
        if (Objects.isNull(left) || Objects.isNull(right)) {
            return false;
        }
        return Objects.equals(left.getObjectType(), right.getObjectType());
    }

    /** 校验值解析器。 */
    private void validateResolver(Function<?, ?> resolver, String name) {
        if (Objects.isNull(resolver)) {
            throw new IllegalArgumentException(name + "不能为空");
        }
    }

    /** 校验过滤列名。 */
    private void validateFilterColumn(String columnName) {
        if (Objects.isNull(columnName) || columnName.trim().isEmpty()) {
            throw new IllegalArgumentException("过滤列名不能为空");
        }
        if (!columnName.trim().matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("过滤列名非法：" + columnName);
        }
    }

    /** 将类型化解析器适配为运行期统一解析器。 */
    @SuppressWarnings("unchecked")
    private Function<TransferRecord, ?> normalizeResolver(Function<? super R, ?> resolver) {
        return entity -> ((Function<TransferRecord, ?>) resolver).apply(entity);
    }

    /** 将父游标转换为关系节点；根节点父游标为 null。 */
    private TransferObjectRelation<?, ?> parentRelation() {
        return parent instanceof TransferObjectRelation ? (TransferObjectRelation<?, ?>) parent : null;
    }

    /** 获取对象类型，避免异常消息再次触发空对象访问。 */
    private String resolveObjectType(TransferObjectDefinition<?> value) {
        return Objects.isNull(value) ? "null" : value.getObjectType();
    }

    /** 当前节点的普通子对象关系。 */
    public static final class ChildRelation {

        private final TransferObjectRelation<?, ?> relation;
        private final Function<TransferRecord, ?> parentValueResolver;
        private final String childFilterColumn;

        private ChildRelation(TransferObjectRelation<?, ?> relation,
                Function<TransferRecord, ?> parentValueResolver, String childFilterColumn) {
            this.relation = relation;
            this.parentValueResolver = parentValueResolver;
            this.childFilterColumn = childFilterColumn;
        }

        public TransferObjectRelation<?, ?> relation() { return relation; }
        public Function<TransferRecord, ?> parentValueResolver() { return parentValueResolver; }
        public String childFilterColumn() { return childFilterColumn; }
    }

    /** 当前节点到父级对象的递归关系。 */
    public static final class RecursiveRelation {

        private final TransferObjectDefinition<?> ancestorDefinition;
        private final Function<TransferRecord, ?> currentValueResolver;
        private final String ancestorFilterColumn;

        private RecursiveRelation(TransferObjectDefinition<?> ancestorDefinition,
                Function<TransferRecord, ?> currentValueResolver, String ancestorFilterColumn) {
            this.ancestorDefinition = ancestorDefinition;
            this.currentValueResolver = currentValueResolver;
            this.ancestorFilterColumn = ancestorFilterColumn;
        }

        public TransferObjectDefinition<?> ancestorDefinition() { return ancestorDefinition; }
        public Function<TransferRecord, ?> currentValueResolver() { return currentValueResolver; }
        public String ancestorFilterColumn() { return ancestorFilterColumn; }
    }
}
