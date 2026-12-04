package io.kkcoca.transfer.control.service;

import io.kkcoca.transfer.control.dao.BatchControlDao;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.exception.ControlException;
import org.junit.Test;

/** 控制账本批次状态流转契约测试。 */
public class ControlServiceBatchStatusTest {

    @Test
    public void shouldAllowCompleteStageFlow() {
        ControlServiceImpl service = createService();

        service.updateBatchStatus(1L, BatchStatus.READY, BatchStatus.RUNNING, null, null);
        service.updateBatchStatus(1L, BatchStatus.RUNNING, BatchStatus.SYNC_DONE, null, null);
        service.updateBatchStatus(1L, BatchStatus.SYNC_DONE, BatchStatus.VERIFY_DONE, null, null);
        service.updateBatchStatus(1L, BatchStatus.VERIFY_DONE, BatchStatus.CLEAN_DONE, null, null);
        service.updateBatchStatus(1L, BatchStatus.CLEAN_DONE, BatchStatus.DONE, null, null);
    }

    @Test(expected = ControlException.class)
    public void shouldRejectSkippedStage() {
        createService().updateBatchStatus(
                1L, BatchStatus.READY, BatchStatus.DONE, null, null);
    }

    @Test(expected = ControlException.class)
    public void shouldRejectDoneToFailed() {
        createService().updateBatchStatus(
                1L, BatchStatus.DONE, BatchStatus.FAILED, FailStage.SYNC, "失败");
    }

    @Test(expected = ControlException.class)
    public void shouldRequireFailureDetail() {
        createService().updateBatchStatus(
                1L, BatchStatus.RUNNING, BatchStatus.FAILED, null, null);
    }

    @Test(expected = ControlException.class)
    public void shouldRejectFailedToReadyOutsideRetryFlow() {
        createService().updateBatchStatus(
                1L, BatchStatus.FAILED, BatchStatus.READY, null, null);
    }

    private ControlServiceImpl createService() {
        ControlServiceImpl service = new ControlServiceImpl();
        service.setBatchControlDao(new SuccessfulBatchControlDao());
        return service;
    }

    private static final class SuccessfulBatchControlDao extends BatchControlDao {
        @Override
        public boolean updateStatus(Long batchId, String fromStatus, String toStatus,
                String failStage, String failReason) {
            return true;
        }
    }
}
