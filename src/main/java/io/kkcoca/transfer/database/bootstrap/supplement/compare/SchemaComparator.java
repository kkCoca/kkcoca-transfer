package io.kkcoca.transfer.database.bootstrap.supplement.compare;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiff;

import java.util.List;

/**
 * 数据库结构比较接口，负责识别源库与目标库之间的结构差异。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public interface SchemaComparator {

    /**
     * 比较来源库和目标库结构。
     *
     * @param sourceSchema 来源库结构
     * @param targetSchema 目标库结构
     * @return 差异列表
     */
    List<SchemaDiff> compare(LogicalSchema sourceSchema, LogicalSchema targetSchema);
}
