package com.szse.mcpserver.inspection;

import com.szse.mcpserver.inspection.controller.InspectionMcpController;
import com.szse.mcpserver.inspection.knowledge.KnowledgeWorkbookSource;
import com.szse.mcpserver.inspection.protocol.InspectionToolRegistry;
import com.szse.mcpserver.inspection.security.InspectionIdentityVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class InspectionServerLauncherTest {
    @Test void tokenIsRequiredAndOnlyNewBusinessContractIsAccepted() {
        var environment=new MockEnvironment();
        assertThatThrownBy(()->InspectionServerLauncher.validate(environment)).hasMessageContaining("service-token");
        environment.withProperty("inspection.service-token","test-only");InspectionServerLauncher.validate(environment);
        environment.withProperty("inspection.api-version","3");assertThatThrownBy(()->InspectionServerLauncher.validate(environment)).hasMessageContaining("contract 4");
    }
    @Test void modeMustBeSupportedAndLiveCanBeSelected() {
        var environment=new MockEnvironment().withProperty("inspection.service-token","test-only").withProperty("inspection.mode","INVALID");
        assertThatThrownBy(()->InspectionServerLauncher.validate(environment)).hasMessageContaining("MOCK or LIVE");
        environment.withProperty("inspection.mode","LIVE");InspectionServerLauncher.validate(environment);
    }
    @Test void freshStandaloneContextHasFourToolsWithoutPlatformData() {
        new WebApplicationContextRunner().withUserConfiguration(InspectionServerLauncher.ServerConfiguration.class)
            .withPropertyValues("inspection.enabled=true","inspection.api-version=4","inspection.mode=MOCK","inspection.service-token=test-only","inspection.jdbc-url=jdbc:h2:mem:"+UUID.randomUUID(),"inspection.initialize-mock-schema=true")
            .run(context->{
                assertThat(context).hasNotFailed().hasSingleBean(InspectionMcpController.class).doesNotHaveBean(KnowledgeWorkbookSource.class).doesNotHaveBean(InspectionIdentityVerifier.class);
                var registry=context.getBean(InspectionToolRegistry.class);assertThat(registry.definitions()).hasSize(4);
                assertThat(registry.execute("list_inspection_tasks",java.util.Map.of("user_id","new-user"),null).data().get("items")).asList().isEmpty();
            });
    }
}
