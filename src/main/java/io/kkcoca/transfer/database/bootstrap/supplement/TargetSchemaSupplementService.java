package io.kkcoca.transfer.database.bootstrap.supplement;

import io.kkcoca.transfer.database.bootstrap.supplement.compare.SchemaComparator;
import io.kkcoca.transfer.database.bootstrap.supplement.execute.LiquibaseSchemaDifferenceApplier;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiff;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaSupplementResult;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizer;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 目标库结构补齐服务，负责标准 SQL 生命周期后的非破坏性结构补齐。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class TargetSchemaSupplementService {

    private static final Logger logger = LoggerFactory.getLogger(TargetSchemaSupplementService.class);

    /** 数据库类型解析器。 */
    private DatabaseResolver databaseResolver;

    /** 结构归一化器，由适配器统一处理数据库类型到具体实现的选择。 */
    private SchemaNormalizer schemaNormalizer;

    /** 结构比较器。 */
    private SchemaComparator schemaComparator;

    /** 结构差异应用器。 */
    private LiquibaseSchemaDifferenceApplier schemaDifferenceApplier;

    /**
     * 设置数据库类型解析器。
     *
     * @param databaseResolver 数据库类型解析器
     */
    public void setDatabaseResolver(DatabaseResolver databaseResolver) {
        this.databaseResolver = databaseResolver;
    }

    /**
     * 设置结构归一化器。
     *
     * @param schemaNormalizer 结构归一化器
     */
    public void setSchemaNormalizer(SchemaNormalizer schemaNormalizer) {
        this.schemaNormalizer = schemaNormalizer;
    }

    /**
     * 设置结构比较器。
     *
     * @param schemaComparator 结构比较器
     */
    public void setSchemaComparator(SchemaComparator schemaComparator) {
        this.schemaComparator = schemaComparator;
    }

    /**
     * 设置结构差异应用器。
     *
     * @param schemaDifferenceApplier 结构差异应用器
     */
    public void setSchemaDifferenceApplier(LiquibaseSchemaDifferenceApplier schemaDifferenceApplier) {
        this.schemaDifferenceApplier = schemaDifferenceApplier;
    }

    /**
     * 执行转储业务表后置结构补齐。
     *
     * @param sourceDataSource 源库数据源
     * @param targetDataSource 目标库数据源
     * @param tableNames 转储业务表名列表
     * @return 补齐结果
     */
    public SchemaSupplementResult supplement(DataSource sourceDataSource, DataSource targetDataSource, List<String> tableNames) {
        long startedNanos = System.nanoTime();
        if (CollectionUtils.isEmpty(tableNames)) {
            String message = "未配置转储业务表范围，无法执行目标库结构补齐";
            logger.error(message);
            return SchemaSupplementResult.failure(message, Collections.<String>emptyList());
        }
        validateDependencies();
        DatabaseType sourceDatabaseType = databaseResolver.resolve(sourceDataSource);
        DatabaseType targetDatabaseType = databaseResolver.resolve(targetDataSource);
        List<String> normalizedTableNames = normalizeTableNames(tableNames);
        if (CollectionUtils.isEmpty(normalizedTableNames)) {
            String message = "转储业务表范围为空，无法执行目标库结构补齐";
            logger.error(message);
            return SchemaSupplementResult.failure(message, Collections.<String>emptyList());
        }
        logger.info("开始执行目标库结构补齐，源库类型：{}，目标库类型：{}，表数量：{}",
                sourceDatabaseType, targetDatabaseType, normalizedTableNames.size());

        long metadataStarted = System.nanoTime();
        LogicalSchema sourceSchema = schemaNormalizer.normalize(sourceDataSource, normalizedTableNames, sourceDatabaseType);
        long sourceMetadataMillis = elapsedMillis(metadataStarted);
        long targetMetadataStarted = System.nanoTime();
        LogicalSchema targetSchema = schemaNormalizer.normalize(targetDataSource, normalizedTableNames, targetDatabaseType);
        long targetMetadataMillis = elapsedMillis(targetMetadataStarted);
        logger.info("目标库结构补齐元数据读取耗时：source={}ms，target={}ms，总计={}ms",
                sourceMetadataMillis, targetMetadataMillis, elapsedMillis(metadataStarted));
        long compareStarted = System.nanoTime();
        List<SchemaDiff> diffs = schemaComparator.compare(sourceSchema, targetSchema);
        logger.info("目标库结构补齐差异比较耗时：{}ms，差异数量={}", elapsedMillis(compareStarted), diffs.size());
        List<String> unsafeDetails = collectUnsafeDetails(diffs);
        List<SchemaDiff> blockingDiffs = diffs.stream()
                .filter(SchemaDiff::isBlocking)
                .collect(Collectors.toList());
        if (!blockingDiffs.isEmpty()) {
            String message = "目标库结构补齐存在阻断差异：" + blockingDiffs.get(0).getUnsafeReason();
            logger.error(message);
            return SchemaSupplementResult.failure(message, unsafeDetails);
        }
        SchemaSupplementResult executeResult = schemaDifferenceApplier.executeDifferences(diffs, targetDataSource,
                targetDatabaseType);
        logger.info("目标库结构补齐DDL阶段完成，累计耗时={}ms，总耗时={}ms",
                elapsedMillis(compareStarted), elapsedMillis(startedNanos));
        List<String> allUnsafeDetails = new ArrayList<String>(unsafeDetails);
        allUnsafeDetails.addAll(executeResult.getUnsafeDetails());
        if (!executeResult.isSuccess()) {
            return new SchemaSupplementResult(false, executeResult.getExecutedCount(), allUnsafeDetails.size(),
                    executeResult.getErrorMessage(), allUnsafeDetails);
        }
        logger.info("目标库结构补齐完成，执行 DDL 数量：{}，跳过差异数量：{}",
                executeResult.getExecutedCount(), allUnsafeDetails.size());
        return SchemaSupplementResult.success(executeResult.getExecutedCount(), allUnsafeDetails.size(), allUnsafeDetails);
    }

    private long elapsedMillis(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    /**
     * 校验必需依赖是否已注入。
     */
    private void validateDependencies() {
        if (Objects.isNull(databaseResolver) || Objects.isNull(schemaNormalizer)
                || Objects.isNull(schemaComparator) || Objects.isNull(schemaDifferenceApplier)) {
            throw new IllegalStateException("目标库结构补齐服务依赖未完整注入");
        }
    }


    /**
     * 归一化补齐表名列表。
     *
     * @param tableNames 原始表名列表
     * @return 归一化表名列表
     */
    private List<String> normalizeTableNames(List<String> tableNames) {
        List<String> normalized = new ArrayList<String>();
        Set<String> logicalNames = new LinkedHashSet<String>();
        for (String tableName : tableNames) {
            if (!StringUtils.hasText(tableName)) {
                continue;
            }
            String physicalHint = tableName.trim();
            String logicalName = LogicalSchema.normalizeIdentifier(physicalHint);
            if (logicalNames.add(logicalName)) {
                // 去重使用规范名，但保留调用方大小写，供源库和目标库分别进行精确物理表匹配。
                normalized.add(physicalHint);
            }
        }
        return normalized;
    }

    /**
     * 收集不可自动执行的差异明细。
     *
     * @param diffs 差异列表
     * @return 危险差异明细
     */
    private List<String> collectUnsafeDetails(List<SchemaDiff> diffs) {
        List<String> details = new ArrayList<String>();
        if (CollectionUtils.isEmpty(diffs)) {
            return details;
        }
        for (SchemaDiff diff : diffs) {
            if (diff.isSafe()) {
                continue;
            }
            String reason = StringUtils.hasText(diff.getUnsafeReason()) ? diff.getUnsafeReason() : diff.getType().name();
            details.add(diff.getTableName() + "：" + reason);
        }
        return details;
    }
}
