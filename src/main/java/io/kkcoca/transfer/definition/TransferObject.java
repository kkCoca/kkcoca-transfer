package io.kkcoca.transfer.definition;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 转储对象元数据，声明转储记录对应的表和固定执行策略。
 *
 * @author by AI.Coding
 * @date 2026-07-10
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface TransferObject {

    /** 对象类型。 */
    String objectType();

    /** 物理表名。 */
    String tableName();

    /** 重复主键写入是否视为成功。 */
    boolean duplicateKeyAsSuccess() default false;

    /** 共享对象清理是否忽略删除数量一致校验。 */
    boolean sharedCleanCountIgnored() default false;

    /** 是否参与索引生命周期治理。 */
    boolean indexLifecycleManaged() default false;

    /** 清理执行模式，普通对象默认跟随批次主流程执行。 */
    CleanMode cleanMode() default CleanMode.INLINE;

    /** 同一物理表允许并行执行的 Clean 分组数。 */
    int cleanConcurrency() default 1;

    /** 是否按本次转储使用的数据库过滤列和值执行 Clean。 */
    boolean cleanByFilterColumn() default false;

    /** 对象固定过滤条件。 */
    Filter[] filters() default {};

    /**
     * 转储对象固定过滤条件注解值。
     *
     * @author by AI.Coding
     * @date 2026-07-10
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target({})
    @interface Filter {

        /** 过滤字段。 */
        String key();

        /** 过滤操作符。 */
        TransferFilterOperator operator();

        /** 过滤值。 */
        String value() default "";
    }
}
