package com.szse.mcpserver.inspection.config;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Map;

@Data @Component @ConfigurationProperties(prefix="inspection")
public class InspectionProperties {
    private boolean enabled;
    /** Contract 4 = release 3.1.0, with explicit Skill-supplied business parameters. */
    private int apiVersion=4;
    private int maxRecipients=20;
    private boolean catalogToolEnabled=true;
    private String taskIdFormat="SHORT_10";
    private Mock mock=new Mock();
    private String mode="MOCK", scopeId="inspection-local", serviceToken="", issuer="mateclaw", audience="ops-inspection", publicKeyPem="";
    private String jdbcUrl="", jdbcUsername="", jdbcPassword="", jdbcDriver="";
    private boolean initializeMockSchema;
    private String timezone="Asia/Shanghai", mockArtifactRoot="data/inspection-mock-v2/artifacts";
    private Knowledge knowledge=new Knowledge();
    private Source modules=new Source(), profile=new Source();
    private List<Subject> subjects=List.of();
    private Legacy legacy=new Legacy();
    private long submittingTimeoutSeconds=120;
    /** MOCK-only fault injection for per-recipient delivery tests. */
    private List<String> mockDeliveryFailureRecipients=List.of();
    @Data public static class Knowledge {
        private String baseUrl="", authorization="", workspaceId="";
        private int timeoutSeconds=15, maxFileBytes=10485760, maxRows=50000;
    }
    @Data public static class Source {
        private String provider="MATECLAW_WIKI_EXCEL", localPath="", kbName="", kbId="", rawId="", sheet="Sheet1";
        /** Optional per-source Wiki connection override; otherwise use inspection.knowledge. */
        private String baseUrl="",authorization="",workspaceId="";
        private String keyColumn="问题", backendValueColumn="答案", userIdColumn="user_id", emailsColumn="emails", enabledColumn="enabled";
        private int maxRecipients=20;
        private String recipientPolicy="PLAN_CREATION_SNAPSHOT";
    }
    @Data public static class Subject {
        private String subject, businessUserId;
        private boolean enabled=true;
        private List<String> allowedModuleIds=List.of();
    }
    @Data public static class Mock {
        private long completionDelaySeconds=30;
        private String outcome="COMPLETED", createBehavior="ACCEPT", cronDialect="SPRING_6";
        private int transientQueryErrors;
    }
    @Data public static class Legacy {
        private boolean contractVerified, multiRecipientVerified, querySupportsClientId, scheduleContractVerified;
        private String baseUrl="", authorization="", createPath="/system_inspection", queryPath="/system_inspection_query";
        private String queryIdField="task_id", successField="", successValue="", taskStatusField="", cronDialect="", scheduleInitialStatus="";
        private String recipientField="", recipientEncoding="ARRAY", recipientSeparator="", scheduleRecipientColumn="";
        private String jdbcUrl="", jdbcUsername="", jdbcPassword="", jdbcDriver="";
        private int timeoutSeconds=20;
        private boolean queryOwnershipVerified;
        private String taskOwnerField="";
        private List<String> pendingStatuses=List.of("CREATED","ACCEPTED","PENDING","QUEUED","RUNNING");
        private List<String> completedStatuses=List.of("COMPLETED","SUCCESS");
        private List<String> failedStatuses=List.of("FAILED","ERROR"), cancelledStatuses=List.of("CANCELLED","CANCELED");
        /** Output name -> verified response path; never pass through the entire backend response. */
        private Map<String,String> resultFields=Map.of("result","result","summary","summary","report_url","report_url","failure_reason","error","delivery_status","email_status");
    }
    /** Historical script snapshots only; not a v2 module catalogue. */
    @Data public static class Item {
        private String id, name, database, checkType, targetGroup;
        private String executor="SYSTEM";
    }
}
