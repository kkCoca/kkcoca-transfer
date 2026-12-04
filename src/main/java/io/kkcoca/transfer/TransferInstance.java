package io.kkcoca.transfer;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;

import java.util.Collections;
import java.util.Map;

/**
 * 一类业务转储能力的代码级转储定义。
 *
 * <p>转储定义必须声明稳定标识、主对象和完整对象关系。主对象范围查询提供安全默认实现，
 * 只有需要业务筛选时才由应用覆盖。</p>
 *
 * @author by AI.Coding
 * @date 2026-08-21
 */
public abstract class TransferInstance<R extends TransferRecord> {

    /** 获取转储定义的稳定唯一标识。 */
    public abstract String key();

    /** 获取主对象定义。 */
    public abstract TransferObjectDefinition<R> rootDefinition();

    /** 获取包含主对象在内的完整对象关联定义。 */
    public abstract TransferObjectRelation<R, Void> definitionRelation();

    /**
     * 当前转储定义是否执行源端清理。
     *
     * <p>默认关闭。源端清理属于业务转储定义，应用必须显式覆盖并返回 {@code true}
     * 才会让未排除的关系对象进入 Cleaner。</p>
     *
     * @return true 表示执行源端清理
     */
    public boolean cleanEnabled() {
        return false;
    }

    /**
     * 构建主对象 ID 查询 SQL。
     *
     * @param request 本次任务请求
     * @return 主对象 ID 查询 SQL
     */
    public String buildRootIdSql(TransferRequest request) {
        TransferObjectDefinition<R> definition = rootDefinition();
        if (definition == null) {
            throw new IllegalStateException("主对象定义不能为空");
        }
        return "select ID from " + definition.getTableName() + " order by ID";
    }

    /**
     * 将请求中的应用参数转换为 SQL 参数。
     *
     * @param request 本次任务请求
     * @return SQL 参数
     */
    public Map<String, Object> buildRootIdParameters(TransferRequest request) {
        if (request == null) {
            return Collections.emptyMap();
        }
        return request.parameters();
    }
}
