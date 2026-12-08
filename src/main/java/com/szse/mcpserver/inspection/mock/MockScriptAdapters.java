package com.szse.mcpserver.inspection.mock;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.gateway.ScriptCapabilityAdapter;
import com.szse.mcpserver.inspection.model.InspectionException;
import java.util.*;

/** No SSH, SQLPlus, UDP, DNS, TLS probing, LLM or mail calls occur here. All measurements are fixtures. */
public final class MockScriptAdapters {
    private MockScriptAdapters() {}
    public static List<ScriptCapabilityAdapter> defaults() { return List.of(new SystemAdapter(),new OracleAdapter(),new CertificateAdapter()); }
    private static Map<String,Object> result(InspectionProperties.Item item, Map<String,Object> details) {
        return Map.of("item_id",item.getId(),"item_name",item.getName(),"executor",item.getExecutor(),
                "mock",true,"data_origin","SYNTHETIC_FIXTURE","details",details);
    }
    private static class SystemAdapter implements ScriptCapabilityAdapter {
        public String kind() {return "SYSTEM";}
        public Map<String,Object> collect(InspectionProperties.Item i,Map<String,Object> p) {
            return result(i,Map.of("node_count",2,"expected_messages",2,"received_messages",2,
                    "collection_protocol","MOCK_UDP","nodes",List.of(
                            Map.of("node","mock-node-01","finding","OK","mock",true),
                            Map.of("node","mock-node-02","finding","HIGH_DISK_USAGE","used_percent",91,"mock",true)),
                    "warning_count",1,"real_udp_sent",false));
        }
    }
    private static class OracleAdapter implements ScriptCapabilityAdapter {
        public String kind() {return "ORACLE";}
        public Map<String,Object> collect(InspectionProperties.Item i,Map<String,Object> p) {
            if (i.getDatabase()==null || !i.getDatabase().matches("[a-zA-Z0-9_]{1,64}")
                    || !Set.of("awr","inspect").contains(i.getCheckType())) {
                throw new InspectionException("INVALID_SCRIPT_CONFIGURATION","Oracle模拟目录缺少数据库或check_type");
            }
            var details=new LinkedHashMap<String,Object>();
            details.put("db_name",i.getDatabase());details.put("check_type",i.getCheckType());
            details.put("hours",p.getOrDefault("hours",24));details.put("primary_node","mock-oracle-primary");
            details.put("lock","MOCK_ACQUIRED");details.put("file_integrity","MOCK_VERIFIED");
            details.put("dfx_log","MOCK_RECORDED");details.put("real_ssh_executed",false);
            details.put("warning_count",1);
            if ("awr".equals(i.getCheckType())) {
                details.put("awr",Map.of("db_time_seconds",3600,"top_wait_event","MOCK_DB_FILE_SEQUENTIAL_READ",
                        "analysis_note","合成AWR样例，无真实数据库诊断意义"));
            } else {
                details.put("tablespace",Map.of("name","MOCK_DATA","used_percent",92));
                details.put("monthly_comparison",Map.of("previous_percent",85,"current_percent",92,"delta_percentage_points",7));
                details.put("disk",Map.of("mount","MOCK_ORACLE_DATA","used_percent",91));
            }
            return result(i,details);
        }
    }
    private static class CertificateAdapter implements ScriptCapabilityAdapter {
        public String kind() {return "CERTIFICATE";}
        public Map<String,Object> collect(InspectionProperties.Item i,Map<String,Object> p) {
            int threshold=((Number)p.getOrDefault("expiry_days",30)).intValue();
            return result(i,Map.of("target_group",Objects.toString(i.getTargetGroup(),"mock-certificate-group"),
                    "warning_threshold_days",threshold,"certificates",List.of(
                            Map.of("endpoint","https://mock-service.example.invalid","days_remaining",12,"status",12<=threshold?"EXPIRING":"VALID","mock",true),
                            Map.of("endpoint","https://mock-healthy.example.invalid","days_remaining",365,"status",365<=threshold?"EXPIRING":"VALID","mock",true)),
                    "warning_count",(12<=threshold?1:0)+(365<=threshold?1:0),"real_tls_scan",false));
        }
    }
}
