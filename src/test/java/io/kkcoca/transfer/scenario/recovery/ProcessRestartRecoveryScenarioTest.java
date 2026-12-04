package io.kkcoca.transfer.scenario.recovery;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** 以两个独立 JVM 证明控制账本断点能跨进程被重新发现。 */
public class ProcessRestartRecoveryScenarioTest {

    @Test
    public void freshJvmShouldDiscoverPersistedSyncCheckpoint() throws Exception {
        Path database = Files.createTempFile("kkcoca-transfer-restart-", ".db");
        try {
            ProcessResult prepared = runProbe("prepare", database);
            assertThat(prepared.exitCode).isZero();
            assertThat(prepared.output).contains("PREPARED task=1 batch=10 status=SYNC_DONE");

            ProcessResult resumed = runProbe("resume", database);
            assertThat(resumed.exitCode).isZero();
            assertThat(resumed.output).contains("RECOVERABLE task=1 batch=10 status=SYNC_DONE");
        } finally {
            Files.deleteIfExists(database);
        }
    }

    private ProcessResult prepareAndKill(Path database) throws Exception {
        String javaExecutable = new File(System.getProperty("java.home"),
                "bin" + File.separator + "java").getAbsolutePath();
        Path outputFile = Files.createTempFile("kkcoca-transfer-restart-prepare-", ".log");
        Process process = new ProcessBuilder(javaExecutable, "-cp",
                System.getProperty("java.class.path"),
                ProcessRestartRecoveryProbe.class.getName(), "prepare",
                database.toAbsolutePath().toString(), "hold")
                .redirectErrorStream(true)
                .redirectOutput(outputFile.toFile())
                .start();
        try {
            long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(20L);
            String output = "";
            while (System.currentTimeMillis() < deadline) {
                output = new String(Files.readAllBytes(outputFile), StandardCharsets.UTF_8);
                if (output.contains("PREPARED task=1 batch=10 status=SYNC_DONE")) {
                    process.destroyForcibly();
                    process.waitFor(5L, TimeUnit.SECONDS);
                    return new ProcessResult(process.exitValue(), output);
                }
                Thread.sleep(50L);
            }
            process.destroyForcibly();
            process.waitFor(5L, TimeUnit.SECONDS);
            throw new AssertionError("prepare probe did not persist checkpoint, output=" + output);
        } finally {
            Files.deleteIfExists(outputFile);
        }
    }
    private ProcessResult runProbe(String mode, Path database) throws Exception {
        String javaExecutable = new File(System.getProperty("java.home"),
                "bin" + File.separator + "java").getAbsolutePath();
        Path outputFile = Files.createTempFile("kkcoca-transfer-restart-probe-", ".log");
        try {
            Process process = new ProcessBuilder(javaExecutable, "-cp",
                    System.getProperty("java.class.path"),
                    ProcessRestartRecoveryProbe.class.getName(), mode,
                    database.toAbsolutePath().toString())
                    .redirectErrorStream(true)
                    .redirectOutput(outputFile.toFile())
                    .start();
            boolean finished = process.waitFor(20L, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(5L, TimeUnit.SECONDS);
            }
            String output = new String(Files.readAllBytes(outputFile), StandardCharsets.UTF_8);
            assertThat(finished)
                    .as("restart recovery probe should finish, output=%s", output)
                    .isTrue();
            return new ProcessResult(process.exitValue(), output);
        } finally {
            Files.deleteIfExists(outputFile);
        }
    }

    private static final class ProcessResult {
        private final int exitCode;
        private final String output;

        private ProcessResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }
}
