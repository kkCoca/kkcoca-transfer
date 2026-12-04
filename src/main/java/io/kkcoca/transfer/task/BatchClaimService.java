package io.kkcoca.transfer.task;

import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.service.ControlService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * 批次领取服务。
 * <p>
 * TaskEngine 决定何时获取批次；本服务保证 Batch 能否领取以及恢复状态的原子正确性。
 * 负责 Transfer 与 Scheduled Clean 批次的原子领取、失败重试和超时恢复，不持有线程池、不主动调度，也不调用 Executor。
 * 已吸收 DataTransferBatchClaimService 和 DataTransferBatchRetryPolicy 的逻辑。
 *
 * @author by AI.Coding
 * @date 2026-06-05
 */
public class BatchClaimService {

    /** 日志记录器。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(BatchClaimService.class);
    /** READY 状态。 */
    private static final String STATUS_READY = "READY";
    /** FAILED 状态。 */
    private static final String STATUS_FAILED = "FAILED";
    /** RUNNING 状态。 */
    private static final String STATUS_RUNNING = "RUNNING";
    /** 默认最大重试次数。 */
    private static final int DEFAULT_MAX_RETRY_COUNT = 3;
    /** 默认 RUNNING 超时时间，分钟。 */
    private static final int DEFAULT_RUNNING_TIMEOUT_MINUTES = 60;
    /** 默认最大领取数量。 */
    private static final int DEFAULT_MAX_CLAIM_COUNT = 1;
    /** 离散领取候选窗口上限，避免高并发配置导致候选查询无界膨胀。 */
    private static final int MAX_CLAIM_CANDIDATE_COUNT = 256;
    /** 允许自动重试的失败阶段集合。 */
    private static final List<String> RETRYABLE_FAIL_STAGES = Arrays.asList(
            FailStage.SYNC.name(),
            FailStage.VERIFY.name(),
            FailStage.CLEAN.name(),
            FailStage.INLINE_CLEAN.name(),
            FailStage.STATUS_UPDATE.name() // 统一 STATUS_UPDATE 可重试口径
    );

    /** 控制账本服务。 */
    private ControlService controlService;
    /** 最大重试次数。 */
    private Integer maxRetryCount = DEFAULT_MAX_RETRY_COUNT;
    /** RUNNING 超时时间，分钟。 */
    private Integer runningTimeoutMinutes = DEFAULT_RUNNING_TIMEOUT_MINUTES;
    /** 最大领取数量。 */
    private Integer maxClaimCount = DEFAULT_MAX_CLAIM_COUNT;

    /**
     * 设置控制账本服务。
     *
     * @param controlService 控制账本服务
     */
    public void setControlService(ControlService controlService) {
        this.controlService = controlService;
    }

    /**
     * 设置最大重试次数。
     *
     * @param maxRetryCount 最大重试次数
     */
    public void setMaxRetryCount(Integer maxRetryCount) {
        this.maxRetryCount = maxRetryCount;
    }

    /**
     * 设置 RUNNING 超时时间。
     *
     * @param runningTimeoutMinutes RUNNING 超时时间，分钟
     */
    public void setRunningTimeoutMinutes(Integer runningTimeoutMinutes) {
        this.runningTimeoutMinutes = runningTimeoutMinutes;
    }

    /**
     * 设置最大领取数量。
     *
     * @param maxClaimCount 最大领取数量
     */
    public void setMaxClaimCount(Integer maxClaimCount) {
        this.maxClaimCount = maxClaimCount;
    }

    /**
     * 原子领取一个 Scheduled Clean 候选批次。
     *
     * @param candidate Clean 候选批次
     * @param workerId 新 Clean owner
     * @return 领取后的批次快照，CAS 冲突时返回 null
     */
    public BatchControl claimScheduledCleanBatch(BatchControl candidate, String workerId) {
        if (Objects.isNull(candidate) || Objects.isNull(candidate.getId()) || !StringUtils.hasText(workerId)) {
            return null;
        }
        Timestamp claimTime = new Timestamp((System.currentTimeMillis() / 1000L) * 1000L);
        boolean claimed;
        if (BatchStatus.CLEANING.name().equals(candidate.getStatus())) {
            // 混合模式由 BatchExecutor 保留 CLEANING 和原 owner，必须按原 owner CAS 完成 handoff。
            claimed = controlService.claimCleaningBatchForHandoff(candidate.getId(), candidate.getWorkerId(),
                    candidate.getClaimTime(), workerId, claimTime);
        } else {
            // VERIFY_DONE 与 FAILED/CLEAN 共用控制层原子领取语义，重试次数只在 FAILED 时增加。
            claimed = controlService.claimBatchForClean(candidate.getId(), workerId, claimTime,
                    resolveMaxRetryCount());
        }
        if (!claimed) {
            return null;
        }
        markClaimed(candidate, BatchStatus.CLEANING.name(), workerId, claimTime);
        return candidate;
    }

    /**
     * 原子恢复一个已确认无物理 Item 活跃的超时 CLEANING 批次。
     *
     * @param batch 超时批次快照
     * @param cleaningTimeoutBefore 超时边界
     * @return 是否成功收敛为 FAILED/CLEAN
     */
    public boolean recoverTimedOutScheduledCleanBatch(BatchControl batch, Timestamp cleaningTimeoutBefore) {
        if (Objects.isNull(batch) || Objects.isNull(batch.getId()) || Objects.isNull(cleaningTimeoutBefore)) {
            return false;
        }
        return controlService.markTimedOutCleaningBatchFailed(batch.getId(), cleaningTimeoutBefore);
    }

    /**
     * 批量领取可执行的批次（完整语义）。
     * <p>
     * 合并 READY/FAILED 可重试/RUNNING 超时恢复逻辑，直接返回已领取批次列表。
     * 已吸收 DataTransferBatchClaimService 和 DataTransferBatchRetryPolicy 的逻辑。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @param maxClaimCount 最大领取数量
     * @return 已领取批次列表，无可用批次时返回空列表
     */
    public List<BatchControl> claimNextBatches(Long taskId, String workerId, int maxClaimCount) {
        if (Objects.isNull(taskId) || !StringUtils.hasText(workerId)) {
            return new ArrayList<BatchControl>();
        }

        try {
            // 技术细节：READY/FAILED/RUNNING 处理逻辑内聚到批次领取服务。
            int effectiveMaxClaimCount = resolveMaxClaimCount(maxClaimCount);
            // MySQL datetime 默认不保留毫秒，领取时间按秒归一，避免 ownership 校验因精度截断失败。
            Timestamp claimTime = new Timestamp((System.currentTimeMillis() / 1000L) * 1000L);
            Timestamp runningTimeoutBefore = getRunningTimeoutBefore(claimTime);

            // 查询候选批次：READY + FAILED 可重试 + RUNNING 超时
            List<BatchControl> candidates = controlService.listClaimCandidates(
                    taskId, runningTimeoutBefore, resolveMaxRetryCount(),
                    resolveCandidateLimit(effectiveMaxClaimCount));
            if (CollectionUtils.isEmpty(candidates)) {
                return new ArrayList<BatchControl>();
            }

            // 领取候选批次
            return claimCandidates(workerId, effectiveMaxClaimCount, claimTime, runningTimeoutBefore, candidates);
        } catch (RuntimeException e) {
            LOGGER.warn("批次领取失败，taskId={}, workerId={}", taskId, workerId, e);
            // 领取异常通常表示控制账本或数据库不可用，不能伪装成无候选批次，否则 TaskEngine 会误判为 RUNNING。
            throw new IllegalStateException("批次领取失败", e);
        }
    }

    /**
     * 领取候选批次。
     * <p>
     * 合并 READY/FAILED/RUNNING 超时恢复逻辑。
     *
     * @param workerId 执行节点标识
     * @param maxClaimCount 最大领取数量
     * @param claimTime 领取时间
     * @param runningTimeoutBefore RUNNING 超时边界
     * @param candidates 候选批次
     * @return 已领取批次
     */
    private List<BatchControl> claimCandidates(String workerId, int maxClaimCount, Timestamp claimTime,
            Timestamp runningTimeoutBefore, List<BatchControl> candidates) {
        List<BatchControl> claimedBatches = new ArrayList<BatchControl>();
        for (BatchControl candidate : spreadCandidates(candidates, maxClaimCount)) {
            if (claimedBatches.size() >= maxClaimCount) {
                break;
            }
            if (claimCandidate(workerId, claimTime, runningTimeoutBefore, candidate)) {
        // 只有条件更新成功的批次才返回，避免并发重复执行。
                claimedBatches.add(candidate);
            }
        }
        return claimedBatches;
    }

    /**
     * 计算离散领取的候选窗口。窗口按领取数平方扩展，使并发线程处理的批次在有序队列中自然拉开。
     */
    private int resolveCandidateLimit(int claimCount) {
        long squared = (long) claimCount * claimCount;
        int bounded = (int) Math.min(squared, MAX_CLAIM_CANDIDATE_COUNT);
        return Math.max(bounded, claimCount);
    }

    /**
     * 将连续候选按等距顺序重排。CAS 领取失败时仍会继续尝试其余候选，兼顾离散度和领取数量。
     */
    private List<BatchControl> spreadCandidates(List<BatchControl> candidates, int claimCount) {
        if (claimCount <= 1 || candidates.size() <= 1) {
            return candidates;
        }
        int step = Math.max((candidates.size() + claimCount - 1) / claimCount, 1);
        List<BatchControl> spread = new ArrayList<BatchControl>(candidates.size());
        for (int offset = 0; offset < step; offset++) {
            for (int index = offset; index < candidates.size(); index += step) {
                spread.add(candidates.get(index));
            }
        }
        return spread;
    }

    /**
     * 领取单个候选批次。
     * <p>
     * 合并 READY/FAILED/RUNNING 超时恢复逻辑。
     *
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param runningTimeoutBefore RUNNING 超时边界
     * @param candidate 候选批次
     * @return 是否领取成功
     */
    private boolean claimCandidate(String workerId, Timestamp claimTime, Timestamp runningTimeoutBefore,
            BatchControl candidate) {
        if (Objects.isNull(candidate) || Objects.isNull(candidate.getId())) {
            return false;
        }
        if (STATUS_READY.equals(candidate.getStatus())) {
            boolean claimed = controlService.claimReadyBatch(candidate.getId(), workerId, claimTime);
            if (claimed) {
                markClaimed(candidate, STATUS_RUNNING, workerId, claimTime);
            }
            return claimed;
        }
        if (STATUS_FAILED.equals(candidate.getStatus())) {
            if (FailStage.CLEAN.name().equals(candidate.getFailStage())) {
                // FAILED/CLEAN 由 TaskEngine 的 Scheduled Clean 路径恢复，禁止 Transfer 调度线程抢占 owner。
                return false;
            }
            return retryFailedThenClaimReady(workerId, claimTime, candidate);
        }
        if (STATUS_RUNNING.equals(candidate.getStatus())) {
            return retryTimedOutRunningThenClaimReady(workerId, claimTime, runningTimeoutBefore, candidate);
        }
        if (BatchStatus.SYNC_DONE.name().equals(candidate.getStatus())
                || BatchStatus.CLEAN_DONE.name().equals(candidate.getStatus())) {
            return claimResumableBatch(workerId, claimTime, runningTimeoutBefore, candidate);
        }
        return false;
    }

    /** 重新领取超时阶段断点，继续执行最近一次已提交阶段之后的逻辑。 */
    private boolean claimResumableBatch(String workerId, Timestamp claimTime,
            Timestamp runningTimeoutBefore, BatchControl candidate) {
        BatchStatus status = BatchStatus.valueOf(candidate.getStatus());
        boolean claimed = controlService.claimResumableBatch(candidate.getId(), status,
                workerId, claimTime, runningTimeoutBefore);
        if (claimed) {
            markClaimed(candidate, status.name(), workerId, claimTime);
        }
        return claimed;
    }

    /**
     * 将超时 RUNNING 批次标记失败后复用 FAILED 重试领取路径。
     *
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param runningTimeoutBefore RUNNING 超时边界
     * @param candidate 候选批次
     * @return 是否领取成功
     */
    private boolean retryTimedOutRunningThenClaimReady(String workerId, Timestamp claimTime, Timestamp runningTimeoutBefore,
            BatchControl candidate) {
        if (!controlService.markTimedOutRunningBatchFailed(candidate.getId(), candidate.getWorkerId(),
                candidate.getClaimTime(), runningTimeoutBefore)) {
            return false;
        }
        candidate.setStatus(STATUS_FAILED);
        candidate.setFailStage(FailStage.STATUS_UPDATE.name());
        return retryFailedThenClaimReady(workerId, claimTime, candidate);
    }

    /**
     * 将失败批次恢复 READY 后按 READY 路径领取。
     *
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param candidate 候选批次
     * @return 是否领取成功
     */
    private boolean retryFailedThenClaimReady(String workerId, Timestamp claimTime, BatchControl candidate) {
        if (FailStage.CLEAN.name().equals(candidate.getFailStage())) {
            return retryFailedThenClaimResume(workerId, claimTime, candidate, FailStage.CLEAN, BatchStatus.VERIFY_DONE);
        }
        if (FailStage.INLINE_CLEAN.name().equals(candidate.getFailStage())) {
            // Verify 已成功持久化，Inline Clean 失败从 VERIFY_DONE 重新进入清理阶段。
            return retryFailedThenClaimResume(workerId, claimTime, candidate,
                    FailStage.INLINE_CLEAN, BatchStatus.VERIFY_DONE);
        }
        if (FailStage.VERIFY.name().equals(candidate.getFailStage())) {
            return retryFailedThenClaimResume(workerId, claimTime, candidate, FailStage.VERIFY, BatchStatus.SYNC_DONE);
        }
        BatchStatus statusUpdateResumeStatus = resolveStatusUpdateResumeStatus(candidate);
        if (Objects.nonNull(statusUpdateResumeStatus)) {
            return retryFailedThenClaimResume(workerId, claimTime, candidate, FailStage.STATUS_UPDATE,
                    statusUpdateResumeStatus);
        }
        // 判断是否允许重试：统一包含 STATUS_UPDATE
        if (!isRetryableFailure(candidate)) {
            return false;
        }
        if (!controlService.retryFailedBatchToReady(candidate.getId(), resolveMaxRetryCount())) {
            return false;
        }
        // FAILED 重试先回到 READY，再复用 READY 条件领取语义，便于审计与人工恢复。
        boolean claimed = controlService.claimReadyBatch(candidate.getId(), workerId, claimTime);
        if (claimed) {
            markClaimed(candidate, STATUS_RUNNING, workerId, claimTime);
        }
        return claimed;
    }

    /**
     * 将阶段失败批次恢复到最近成功阶段并直接领取。
     *
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param candidate 候选批次
     * @param failStage 失败阶段
     * @param resumeStatus 恢复状态
     * @return 是否领取成功
     */
    private boolean retryFailedThenClaimResume(String workerId, Timestamp claimTime, BatchControl candidate,
            FailStage failStage, BatchStatus resumeStatus) {
        if (!isRetryableFailure(candidate)) {
            return false;
        }
        // 清理/校验失败前的同步结果已经提交，重试必须从阶段断点继续，避免重复同步业务表。
        boolean claimed = controlService.claimFailedBatchForRetry(candidate.getId(), failStage, resumeStatus,
                workerId, claimTime, resolveMaxRetryCount());
        if (claimed) {
            markClaimed(candidate, resumeStatus.name(), workerId, claimTime);
        }
        return claimed;
    }

    /**
     * 根据 STATUS_UPDATE 目标状态推导恢复断点。
     *
     * @param candidate 候选批次
     * @return 可恢复断点，无法确认时返回 null
     */
    private BatchStatus resolveStatusUpdateResumeStatus(BatchControl candidate) {
        if (Objects.isNull(candidate) || !FailStage.STATUS_UPDATE.name().equals(candidate.getFailStage())
                || !StringUtils.hasText(candidate.getFailReason())) {
            return null;
        }
        // 仅接受统一稳定编码，禁止再根据中文描述或冒号内容推断恢复状态。
        return StatusUpdateFailure.resolveResumeStatus(candidate.getFailReason());
    }

    /**
     * 刷新已领取批次快照。
     *
     * @param candidate 候选批次
     * @param status 领取后的状态
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     */
    private void markClaimed(BatchControl candidate, String status, String workerId, Timestamp claimTime) {
        candidate.setStatus(status);
        candidate.setWorkerId(workerId);
        candidate.setClaimTime(claimTime);
        candidate.setFailStage(null);
        candidate.setFailReason(null);
    }

    /**
     * 判断失败批次是否允许重试。
     * <p>
     * 统一可重试失败阶段集合：SYNC/VERIFY/INLINE_CLEAN/CLEAN/STATUS_UPDATE。
     *
     * @param batch 批次控制记录
     * @return 是否允许重试
     */
    public boolean isRetryableFailure(BatchControl batch) {
        if (Objects.isNull(batch) || !STATUS_FAILED.equals(batch.getStatus())) {
            return false;
        }
        // 只有执行链路阶段失败才自动重试，生产期失败保留 FAILED 等待人工处理
        if (!RETRYABLE_FAIL_STAGES.contains(batch.getFailStage())) {
            return false;
        }
        return canRetry(batch.getRetryCount());
    }

    /**
     * 判断失败批次是否已经成为不可重试的终态失败。
     *
     * @param batch 批次控制记录
     * @return FAILED 且不再允许重试时返回 true
     */
    public boolean isTerminalFailure(BatchControl batch) {
        return Objects.nonNull(batch) && STATUS_FAILED.equals(batch.getStatus())
                && !isRetryableFailure(batch);
    }

    /**
     * 判断重试次数是否仍在上限内。
     *
     * @param retryCount 当前重试次数
     * @return 是否允许继续重试
     */
    private boolean canRetry(Integer retryCount) {
        return Objects.isNull(retryCount) || retryCount < resolveMaxRetryCount();
    }

    /**
     * 获取 RUNNING 超时判断边界。
     *
     * @param now 当前时间
     * @return 超时边界时间
     */
    private Timestamp getRunningTimeoutBefore(Timestamp now) {
        return new Timestamp(now.getTime() - resolveRunningTimeoutMillis());
    }

    /**
     * 解析有效的最大重试次数。
     *
     * @return 有效的最大重试次数
     */
    private int resolveMaxRetryCount() {
        return Objects.isNull(maxRetryCount) ? DEFAULT_MAX_RETRY_COUNT : maxRetryCount;
    }

    /**
     * 解析最大领取数量。
     * <p>
     * 当传入值 <= 0 时，使用实例配置的 maxClaimCount；若实例配置也不合法，则回退默认值。
     *
     * @param requestMaxClaimCount 请求指定的最大领取数量
     * @return 有效最大领取数量
     */
    private int resolveMaxClaimCount(int requestMaxClaimCount) {
        if (requestMaxClaimCount > 0) {
            return requestMaxClaimCount;
        }
        // 传入值 <= 0 时回退到实例配置
        if (Objects.nonNull(maxClaimCount) && maxClaimCount > 0) {
            return maxClaimCount;
        }
        return DEFAULT_MAX_CLAIM_COUNT;
    }

    /**
     * 解析 RUNNING 超时毫秒数。
     *
     * @return RUNNING 超时毫秒数
     */
    private long resolveRunningTimeoutMillis() {
        int timeoutMinutes = Objects.isNull(runningTimeoutMinutes) ? DEFAULT_RUNNING_TIMEOUT_MINUTES : runningTimeoutMinutes;
        return timeoutMinutes * 60 * 1000L;
    }
}
