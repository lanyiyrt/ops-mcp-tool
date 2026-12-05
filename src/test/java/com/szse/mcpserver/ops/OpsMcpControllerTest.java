package com.szse.mcpserver.ops;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OpsMcpControllerTest {
    private final OpsSshService ssh = mock(OpsSshService.class);
    private final OpsApprovalVerifier approvals = mock(OpsApprovalVerifier.class);
    private final OpsMcpController controller = new OpsMcpController(ssh, approvals, "test-secret");

    @Test
    void requiresAuthorizationAndRejectsShellMetacharacters() {
        var valid = rpc("service_status", Map.of("service", "acs", "nodes", List.of("192.0.2.4")));
        assertThat(controller.rpc("", valid).getStatusCode().value()).isEqualTo(401);
        assertThat(controller.rpc("Bearer test-secret", rpc("service_status",
                Map.of("service", "acs; id", "nodes", List.of("192.0.2.4")))).getBody())
                .isInstanceOfSatisfying(Map.class, result -> assertThat(result).containsKey("error"));
        verifyNoInteractions(ssh);
    }

    @Test
    void dispatchesOneServiceWithMultipleValidatedNodesAndAnApprovalId() throws Exception {
        var approval = UUID.randomUUID();
        var nodes = List.of("192.0.2.4", "192.0.2.5");
        var request = rpc("restart_service", Map.of("service", "acs", "nodes", nodes, "approval_id", approval.toString()));
        var denied = (Map<?, ?>) controller.rpc("Bearer test-secret", request).getBody();
        assertThat(((Map<?, ?>) denied.get("result")).get("isError")).isEqualTo(true);
        verifyNoInteractions(ssh);

        when(approvals.permits(approval, "acs", nodes)).thenReturn(true);
        when(ssh.run("acs", nodes, approval, true)).thenReturn(List.of(
                new OpsSshService.NodeResult(nodes.get(0), "RESTARTED", ""),
                new OpsSshService.NodeResult(nodes.get(1), "BUSY", "")));
        var result = controller.rpc("Bearer test-secret", request);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).isInstanceOfSatisfying(Map.class, body -> assertThat(body).containsKey("result"));
        verify(ssh).run("acs", nodes, approval, true);
    }

    private static Map<String, Object> rpc(String tool, Map<String, Object> arguments) {
        return Map.of("jsonrpc", "2.0", "id", "test", "method", "tools/call",
                "params", Map.of("name", tool, "arguments", arguments));
    }
}
