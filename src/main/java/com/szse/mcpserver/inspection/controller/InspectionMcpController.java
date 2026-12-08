package com.szse.mcpserver.inspection.controller;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.model.InspectionException;
import com.szse.mcpserver.inspection.model.InspectionResult;
import com.szse.mcpserver.inspection.protocol.InspectionToolRegistry;
import com.szse.mcpserver.inspection.security.InspectionIdentityVerifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@RestController
@ConditionalOnProperty(name = "inspection.enabled", havingValue = "true")
public class InspectionMcpController {
    private static final List<String> VERSIONS=List.of("2025-11-25","2025-06-18","2025-03-26");
    private final InspectionProperties p;
    private final InspectionToolRegistry tools;
    private final InspectionIdentityVerifier identities;
    private final ObjectMapper json;
    @Autowired
    public InspectionMcpController(InspectionProperties p,InspectionToolRegistry tools,ObjectProvider<InspectionIdentityVerifier> identities,ObjectMapper json) {
        this(p,tools,identities.getIfAvailable(),json);
    }
    public InspectionMcpController(InspectionProperties p,InspectionToolRegistry tools,InspectionIdentityVerifier identities,ObjectMapper json) {
        this.p=p; this.tools=tools; this.identities=identities; this.json=json;
    }
    @PostMapping(path="/mcp/inspection",produces="application/json")
    public ResponseEntity<?> rpc(@RequestHeader(value="Authorization",defaultValue="")String auth,
                                 @RequestBody Map<String,Object> body) {
        if (p.getServiceToken().isBlank() || !MessageDigest.isEqual(auth.getBytes(StandardCharsets.UTF_8),
                ("Bearer "+p.getServiceToken()).getBytes(StandardCharsets.UTF_8))) return ResponseEntity.status(401).build();
        Object id=body.get("id");
        if (!"2.0".equals(body.get("jsonrpc")) || !(body.get("method") instanceof String method)) return error(id,-32600,"Invalid request");
        if (!body.containsKey("id")) return ResponseEntity.accepted().build();
        if (!(id instanceof String || id instanceof Number)) return error(null,-32600,"Invalid request ID");
        try {
            Map<String,Object> params=body.get("params")==null ? Map.of() : (Map<String,Object>)body.get("params");
            Object result=switch (method) {
                case "initialize" -> Map.of("protocolVersion",VERSIONS.contains(params.get("protocolVersion")) ? params.get("protocolVersion") : VERSIONS.getFirst(),
                        "capabilities",Map.of("tools",Map.of()),"serverInfo",Map.of("name","ops-inspection","version",p.getApiVersion()==4?"3.1.0":p.getApiVersion()==3?"3.0.0":"2.2.0"));
                case "ping" -> Map.of();
                case "tools/list" -> Map.of("tools",tools.definitions());
                case "tools/call" -> call(params);
                default -> null;
            };
            return result==null ? error(id,-32601,"Method not found") : ResponseEntity.ok(Map.of("jsonrpc","2.0","id",id,"result",result));
        } catch (SecurityException e) {
            return ResponseEntity.ok(Map.of("jsonrpc","2.0","id",id,"result",toolResult(
                    InspectionResult.of("FORBIDDEN","调用身份无效或已过期"),true)));
        } catch (IllegalArgumentException | ClassCastException e) { return error(id,-32602,"Invalid inspection arguments"); }
        catch (Exception e) {
            return ResponseEntity.ok(Map.of("jsonrpc","2.0","id",id,"result",toolResult(
                    InspectionResult.of("DEPENDENCY_UNAVAILABLE","巡检依赖暂不可用，请保留原编号并稍后查询"),true)));
        }
    }
    private Object call(Map<String,Object> params) {
        if (!(params.get("name") instanceof String name) || !tools.contains(name)
                || !(params.get("arguments") instanceof Map<?,?> raw)) throw new IllegalArgumentException();
        Map<String,Object> args=new LinkedHashMap<>((Map<String,Object>)raw);
        var context=p.getApiVersion()==4?null:identities.verify(args);
        for(String key:List.of("__mateclaw_token__","__mateclaw_user__","__mateclaw_request__"))args.remove(key);
        try { return toolResult(tools.execute(name,args,context),false); }
        catch (InspectionException e) { return toolResult(InspectionResult.of(e.code(),e.getMessage()),
                !Set.of("SUBMITTING","SUBMIT_UNKNOWN").contains(e.code())); }
    }
    private Map<String,Object> toolResult(InspectionResult result,boolean error) {
        return Map.of("isError",error,"structuredContent",result,
                "content",List.of(Map.of("type","text","text",json.writeValueAsString(result))));
    }
    private static ResponseEntity<?> error(Object id,int code,String message) {
        var response=new LinkedHashMap<String,Object>();
        response.put("jsonrpc","2.0"); response.put("id",id); response.put("error",Map.of("code",code,"message",message));
        return ResponseEntity.ok(response);
    }
}
