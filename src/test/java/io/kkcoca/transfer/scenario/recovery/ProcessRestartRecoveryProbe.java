package io.kkcoca.transfer.scenario.recovery;

import io.kkcoca.transfer.control.dao.BatchControlDao;
import io.kkcoca.transfer.control.dao.TaskControlDao;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.init.ControlTableInitializer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.util.List;

/** 独立 JVM 使用的控制账本重启恢复探针。 */
public final class ProcessRestartRecoveryProbe {

    private ProcessRestartRecoveryProbe() {
    }

    public static void main(String[] args) {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException("usage: <prepare|resume> <sqlite-file> [hold]");
        }
        DataSource dataSource = dataSource(args[1]);
        if ("prepare".equals(args[0])) {
            prepare(dataSource);
        } else if ("resume".equals(args[0])) {
            resume(dataSource);
        } else {
            throw new IllegalArgumentException("unknown mode: " + args[0]);
        }
    }

    private static void holdUntilKilled() {
        try {
            Thread.sleep(Long.MAX_VALUE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    private static void prepare(DataSource dataSource) {
        ControlTableInitializer initializer = new ControlTableInitializer();
        initializer.setSourceDataSource(dataSource);
        initializer.initializeSourceControlTables();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Timestamp stale = new Timestamp(System.currentTimeMillis() - 120000L);
        jdbc.update("insert into DT_TRANSFER_TASK"
                        + "(ID,TASK_NAME,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,TOTAL_BATCH_COUNT,"
                        + "SUCCESS_BATCH_COUNT,FAILED_BATCH_COUNT,STATUS,CREATE_TIME,UPDATE_TIME)"
                        + " values(?,?,?,?,?,?,?,?,?,?,?)",
                1L, "restart recovery", "history-order", "SCN_ORDER", "Order",
                1, 0, 0, "RUNNING", stale, stale);
        jdbc.update("insert into DT_TRANSFER_BATCH"
                        + "(ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,"
                        + "BATCH_SIZE,STATUS,RETRY_COUNT,CREATE_TIME,UPDATE_TIME)"
                        + " values(?,?,?,?,?,?,?,?,?,?,?,?)",
                10L, 1L, 1, "history-order", "SCN_ORDER", "Order", "1", 1,
                "SYNC_DONE", 0, stale, stale);
        System.out.println("PREPARED task=1 batch=10 status=SYNC_DONE");
    }

    private static void resume(DataSource dataSource) {
        TaskControlDao taskDao = new TaskControlDao();
        taskDao.setDataSource(dataSource);
        BatchControlDao batchDao = new BatchControlDao();
        batchDao.setDataSource(dataSource);
        Timestamp timeoutBefore = new Timestamp(System.currentTimeMillis() - 60000L);
        List<TaskControl> tasks = taskDao.listExecutableTasks(timeoutBefore, 3, 10);
        if (tasks.size() != 1 || !Long.valueOf(1L).equals(tasks.get(0).getId())) {
            throw new IllegalStateException("fresh JVM did not discover persisted task: " + tasks.size());
        }
        List<BatchControl> batches = batchDao.listClaimCandidates(1L, timeoutBefore, 3, 10);
        if (batches.size() != 1 || !Long.valueOf(10L).equals(batches.get(0).getId())
                || !"SYNC_DONE".equals(batches.get(0).getStatus())) {
            throw new IllegalStateException("fresh JVM did not discover persisted checkpoint");
        }
        System.out.println("RECOVERABLE task=1 batch=10 status=SYNC_DONE");
    }

    private static DataSource dataSource(String path) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.sqlite.JDBC");
        dataSource.setUrl("jdbc:sqlite:" + path);
        return dataSource;
    }
}
