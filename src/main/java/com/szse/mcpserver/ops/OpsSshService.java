package com.szse.mcpserver.ops;

import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Service
public class OpsSshService {
    private static final Duration TIMEOUT = Duration.ofSeconds(100);
    private static final String RESTART = "bash -ic 'stopapp && startapp'";
    private static final String STATUS = "bash -ic 'status'";

    private final ObjectMapper json = new ObjectMapper();
    private final Semaphore slots = new Semaphore(4, true);
    private final String ssh;
    private final String identity;
    private final String knownHosts;
    private final Path ledger;

    public OpsSshService(@Value("${ops.ssh.command:ssh}") String ssh,
                         @Value("${ops.ssh.identity:}") String identity,
                         @Value("${ops.ssh.known-hosts:}") String knownHosts,
                         @Value("${ops.ledger:./data/ops-restart}") String ledger) {
        this.ssh = ssh;
        this.identity = identity;
        this.knownHosts = knownHosts;
        this.ledger = Path.of(ledger);
    }

    public record NodeResult(String node, String outcome, String detail) {}

    public List<NodeResult> run(String service, List<String> nodes, UUID approval, boolean restart) {
        if (identity.isBlank() || knownHosts.isBlank()) {
            throw new IllegalStateException("SSH identity and known_hosts are required");
        }
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<NodeResult>> jobs = nodes.stream().<Callable<NodeResult>>map(node ->
                    () -> execute(service, node, approval, restart)).toList();
            var futures = executor.invokeAll(jobs);
            List<NodeResult> results = new ArrayList<>(nodes.size());
            for (int index = 0; index < futures.size(); index++) {
                try {
                    results.add(futures.get(index).get());
                } catch (java.util.concurrent.ExecutionException e) {
                    results.add(new NodeResult(nodes.get(index), "UNKNOWN", "执行结果无法确认"));
                }
            }
            return results;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("MCP call interrupted", e);
        }
    }

    private NodeResult execute(String service, String node, UUID approval, boolean restart) throws InterruptedException {
        slots.acquire();
        try {
            if (!restart) {
                NodeResult status = runSsh(service, node, STATUS);
                // Status is read-only. Allow transient SSH and readiness delays after a restart.
                for (int attempt = 0; attempt < 2 && !"RUNNING".equals(status.outcome()); attempt++) {
                    Thread.sleep(2000);
                    status = runSsh(service, node, STATUS);
                }
                return status;
            }
            Files.createDirectories(ledger);
            String target = service + "-" + node;
            try (var channel = FileChannel.open(ledger.resolve(target + ".lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = channel.tryLock()) {
                if (lock == null) return new NodeResult(node, "BUSY", "该节点已有重启操作");
                Path record = ledger.resolve(approval + "-" + target + ".json");
                if (Files.exists(record)) {
                    return Files.size(record) == 0
                            ? new NodeResult(node, "UNKNOWN", "曾发起重启，结果待核实")
                            : json.readValue(record.toFile(), NodeResult.class);
                }
                Files.createFile(record);
                NodeResult result = runSsh(service, node, RESTART);
                Path temp = Files.createTempFile(ledger, "result-", ".tmp");
                try {
                    json.writeValue(temp.toFile(), result);
                    Files.move(temp, record, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(temp);
                }
                return result;
            } catch (OverlappingFileLockException e) {
                return new NodeResult(node, "BUSY", "该节点已有重启操作");
            }
        } catch (IOException e) {
            return new NodeResult(node, "UNKNOWN", "执行或记录失败，需核实节点状态");
        } finally {
            slots.release();
        }
    }

    NodeResult runSsh(String service, String node, String command) throws IOException, InterruptedException {
        String hostFile = Path.of(knownHosts).toAbsolutePath().toString().replace('\\', '/');
        Process process = new ProcessBuilder(ssh, "-n", "-T", "-F", "none",
                "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes", "-o", "ConnectTimeout=10",
                "-o", "StrictHostKeyChecking=yes", "-o", "GlobalKnownHostsFile=none", "-o", "UserKnownHostsFile=\"" + hostFile + "\"",
                "-i", Path.of(identity).toAbsolutePath().toString(), service + "@" + node, command)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(STATUS.equals(command) ? 20 : TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                return new NodeResult(node, "UNKNOWN", "SSH 超时，远端执行结果待核实");
            }
            int exit = process.exitValue();
            if (exit == 255) return new NodeResult(node, "UNKNOWN", "SSH 连接失败或中断");
            if (RESTART.equals(command)) {
                return exit == 0 ? new NodeResult(node, "RESTARTED", "stopapp 和 startapp 已成功")
                        : new NodeResult(node, "FAILED", "重启别名返回退出码 " + exit);
            }
            return switch (exit) {
                case 0 -> new NodeResult(node, "RUNNING", "status 返回 0");
                case 1 -> new NodeResult(node, "NOT_RUNNING", "status 返回 1");
                default -> new NodeResult(node, "UNKNOWN", "status 返回非预期退出码 " + exit);
            };
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor();
            }
        }
    }
}


