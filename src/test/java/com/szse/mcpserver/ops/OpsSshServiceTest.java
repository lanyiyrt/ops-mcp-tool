package com.szse.mcpserver.ops;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class OpsSshServiceTest {
    @TempDir Path directory;

    @Test
    void restartsFourNodesConcurrentlyAndDoesNotRepeatAnApproval() throws Exception {
        var ssh = spy(new OpsSshService("ssh", "identity", "known-hosts", directory.toString()));
        var allStarted = new CountDownLatch(4);
        String command = "bash -ic 'stopapp && startapp'";
        doAnswer(invocation -> {
            allStarted.countDown();
            assertTrue(allStarted.await(3, TimeUnit.SECONDS));
            return new OpsSshService.NodeResult(invocation.getArgument(1), "RESTARTED", "");
        }).when(ssh).runSsh(eq("acs"), anyString(), eq(command));

        var nodes = List.of("192.0.2.10", "192.0.2.11", "192.0.2.12", "192.0.2.13");
        UUID approval = UUID.randomUUID();
        var results = ssh.run("acs", nodes, approval, true);
        assertEquals(List.of("RESTARTED", "RESTARTED", "RESTARTED", "RESTARTED"),
                results.stream().map(OpsSshService.NodeResult::outcome).toList());
        assertEquals(results, ssh.run("acs", nodes, approval, true));
        verify(ssh, times(4)).runSsh(eq("acs"), anyString(), eq(command));
    }

    @Test
    void retriesTransientStatusWithoutInvokingRestart() throws Exception {
        var ssh = spy(new OpsSshService("ssh", "identity", "known-hosts", directory.toString()));
        String node = "192.0.2.10";
        String status = "bash -ic 'status'";
        org.mockito.Mockito.doReturn(new OpsSshService.NodeResult(node, "UNKNOWN", "transient"),
                        new OpsSshService.NodeResult(node, "RUNNING", ""))
                .when(ssh).runSsh("acs", node, status);

        assertEquals("RUNNING", ssh.run("acs", List.of(node), null, false).getFirst().outcome());
        verify(ssh, times(2)).runSsh("acs", node, status);
        verify(ssh, org.mockito.Mockito.never()).runSsh("acs", node, "bash -ic 'stopapp && startapp'");
    }
}
