package io.kkcoca.transfer.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 数据转储引擎启动期配置。
 * <p>
 * 仅包含线程、批次、重试等技术参数；数据源和业务转储条件由宿主应用管理。
 * 未显式配置时使用经过生产画像验证的内置默认值。
 *
 * @author by AI.Coding
 * @date 2026-07-17
 */
@ConfigurationProperties(prefix = "datatransfer.engine")
public class EngineProperties {


    private Integer syncThreads = 8;
    private Integer cleanThreads = 8;
    private Integer rootBatchSize = 500;
    private Integer cleanDeleteBatchSize = 500;
    private Integer cleanTransactionSize = 5000;
    private Integer writerJdbcBatchSize = 5000;
    private Integer cleanQueryTimeoutSeconds = 600;
    private Integer maxClaimCount = 8;
    private Integer maxRetryCount = 3;
    private Integer runningTimeoutMinutes = 60;
    private Long idWorker = 1L;
    private Integer windowShutdownBufferMinutes = 10;
    private Map<String, Integer> tailCleanConcurrency = new LinkedHashMap<String, Integer>();

    /** 解析对象在 Clean 收尾阶段允许的表级并行度。 */
    public int resolveTailCleanConcurrency(String objectType, int definitionDefault) {
        String normalizedObjectType = normalizeObjectType(objectType);
        for (Map.Entry<String, Integer> entry : tailCleanConcurrency.entrySet()) {
            if (normalizedObjectType.equals(normalizeObjectType(entry.getKey()))
                    && Objects.nonNull(entry.getValue()) && entry.getValue().intValue() > 0) {
                return entry.getValue().intValue();
            }
        }
        return definitionDefault > 0 ? definitionDefault : 1;
    }

    private String normalizeObjectType(String objectType) {
        if (!StringUtils.hasText(objectType)) {
            return "";
        }
        return objectType.toLowerCase(Locale.ENGLISH).replace("-", "").replace("_", "").replace(".", "");
    }

    public Integer getSyncThreads() { return syncThreads; }
    public void setSyncThreads(Integer syncThreads) { this.syncThreads = syncThreads; }
    public Integer getCleanThreads() { return cleanThreads; }
    public void setCleanThreads(Integer cleanThreads) { this.cleanThreads = cleanThreads; }
    public Integer getRootBatchSize() { return rootBatchSize; }
    public void setRootBatchSize(Integer rootBatchSize) { this.rootBatchSize = rootBatchSize; }
    public Integer getCleanDeleteBatchSize() { return cleanDeleteBatchSize; }
    public void setCleanDeleteBatchSize(Integer cleanDeleteBatchSize) { this.cleanDeleteBatchSize = cleanDeleteBatchSize; }
    public Integer getCleanTransactionSize() { return cleanTransactionSize; }
    public void setCleanTransactionSize(Integer cleanTransactionSize) { this.cleanTransactionSize = cleanTransactionSize; }
    public Integer getWriterJdbcBatchSize() { return writerJdbcBatchSize; }
    public void setWriterJdbcBatchSize(Integer writerJdbcBatchSize) { this.writerJdbcBatchSize = writerJdbcBatchSize; }
    public Integer getCleanQueryTimeoutSeconds() { return cleanQueryTimeoutSeconds; }
    public void setCleanQueryTimeoutSeconds(Integer cleanQueryTimeoutSeconds) { this.cleanQueryTimeoutSeconds = cleanQueryTimeoutSeconds; }
    public Integer getMaxClaimCount() { return maxClaimCount; }
    public void setMaxClaimCount(Integer maxClaimCount) { this.maxClaimCount = maxClaimCount; }
    public Integer getMaxRetryCount() { return maxRetryCount; }
    public void setMaxRetryCount(Integer maxRetryCount) { this.maxRetryCount = maxRetryCount; }
    public Integer getRunningTimeoutMinutes() { return runningTimeoutMinutes; }
    public void setRunningTimeoutMinutes(Integer runningTimeoutMinutes) { this.runningTimeoutMinutes = runningTimeoutMinutes; }
    public Long getIdWorker() { return idWorker; }
    public void setIdWorker(Long idWorker) { this.idWorker = idWorker; }
    public Integer getWindowShutdownBufferMinutes() { return windowShutdownBufferMinutes; }
    public void setWindowShutdownBufferMinutes(Integer windowShutdownBufferMinutes) { this.windowShutdownBufferMinutes = windowShutdownBufferMinutes; }
    public Map<String, Integer> getTailCleanConcurrency() { return tailCleanConcurrency; }
    public void setTailCleanConcurrency(Map<String, Integer> tailCleanConcurrency) {
        this.tailCleanConcurrency = Objects.isNull(tailCleanConcurrency)
                ? new LinkedHashMap<String, Integer>() : tailCleanConcurrency;
    }
}
