package io.kkcoca.transfer.control.service;

import io.kkcoca.transfer.control.dao.BatchControlDao;
import io.kkcoca.transfer.control.dao.ItemControlDao;
import io.kkcoca.transfer.control.dao.TaskControlDao;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.util.IdService;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

/**
 * 控制账本 ID 生成职责测试。
 *
 * @author by AI.Coding
 * @date 2026-08-26
 */
public class ControlServiceIdGenerationTest {

    /**
     * 空 ID 应由控制服务调用对应类型的生成方法并回填。
     */
    @Test
    public void createShouldGenerateMissingIdsWithMatchingMethods() {
        IdService idService = mock(IdService.class);
        when(idService.nextTaskId()).thenReturn(101L);
        when(idService.nextBatchId()).thenReturn(201L);
        when(idService.nextItemId()).thenReturn(301L);
        ControlServiceImpl service = createService(idService);
        TaskControl task = new TaskControl();
        BatchControl batch = new BatchControl();
        ItemControl item = new ItemControl();

        assertEquals(Long.valueOf(101L), service.createTask(task));
        assertEquals(Long.valueOf(201L), service.createBatch(batch));
        assertEquals(Long.valueOf(301L), service.createItem(item));
        assertEquals(Long.valueOf(101L), task.getId());
        assertEquals(Long.valueOf(201L), batch.getId());
        assertEquals(Long.valueOf(301L), item.getId());
        verify(idService).nextTaskId();
        verify(idService).nextBatchId();
        verify(idService).nextItemId();
    }

    /**
     * 预设 ID 应保持不变且不消耗任何控制账本 ID。
     */
    @Test
    public void createShouldPreservePresetIds() {
        IdService idService = mock(IdService.class);
        ControlServiceImpl service = createService(idService);
        TaskControl task = new TaskControl();
        task.setId(102L);
        BatchControl batch = new BatchControl();
        batch.setId(202L);
        ItemControl item = new ItemControl();
        item.setId(302L);

        assertEquals(Long.valueOf(102L), service.createTask(task));
        assertEquals(Long.valueOf(202L), service.createBatch(batch));
        assertEquals(Long.valueOf(302L), service.createItem(item));
        verify(idService, never()).nextTaskId();
        verify(idService, never()).nextBatchId();
        verify(idService, never()).nextItemId();
    }

    /**
     * 创建具备完整依赖的控制服务。
     *
     * @param idService 统一 ID 服务
     * @return 控制服务实现
     */
    private ControlServiceImpl createService(IdService idService) {
        ControlServiceImpl service = new ControlServiceImpl();
        service.setTaskControlDao(mock(TaskControlDao.class));
        service.setBatchControlDao(mock(BatchControlDao.class));
        service.setItemControlDao(mock(ItemControlDao.class));
        service.setIdService(idService);
        return service;
    }
}
