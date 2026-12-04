package io.kkcoca.transfer.autoconfigure;

import io.kkcoca.transfer.control.dao.BatchControlDao;
import io.kkcoca.transfer.control.dao.ItemControlDao;
import io.kkcoca.transfer.control.dao.TaskControlDao;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.control.service.ControlServiceImpl;
import io.kkcoca.transfer.properties.EngineProperties;
import io.kkcoca.transfer.util.IdService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/** 装配 Task、Batch 和 Item 控制账本及其标识服务。 */
@Configuration(proxyBeanMethods = false)
class TransferControlConfiguration {

    @Bean
    ControlService controlService(@Qualifier("sourceDataSource") DataSource sourceDataSource, IdService idService) {
        TaskControlDao taskControlDao = new TaskControlDao();
        taskControlDao.setDataSource(sourceDataSource);
        BatchControlDao batchControlDao = new BatchControlDao();
        batchControlDao.setDataSource(sourceDataSource);
        ItemControlDao itemControlDao = new ItemControlDao();
        itemControlDao.setDataSource(sourceDataSource);
        ControlServiceImpl service = new ControlServiceImpl();
        service.setTaskControlDao(taskControlDao);
        service.setBatchControlDao(batchControlDao);
        service.setItemControlDao(itemControlDao);
        service.setIdService(idService);
        return service;
    }

    @Bean
    IdService idService(EngineProperties properties) {
        IdService idService = new IdService();
        idService.setWorkerNo(properties.getIdWorker());
        return idService;
    }
}
