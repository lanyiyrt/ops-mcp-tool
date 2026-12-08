package com.szse.mcpserver.inspection.knowledge;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.model.InspectionException;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import tools.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

/** Bounded raw-material reader. Credentials and source URLs never come from the model. */
public class KnowledgeWorkbookSource {
    private final InspectionProperties p;
    private final HttpClient http;
    private final ObjectMapper json;
    public KnowledgeWorkbookSource(InspectionProperties p,HttpClient http,ObjectMapper json) {
        this.p=p;this.http=http;this.json=json;
        if(http.followRedirects()!=HttpClient.Redirect.NEVER)throw new IllegalStateException("Knowledge redirects must be disabled");
    }
    public record Material(byte[] bytes,String version,Map<String,Object> source) {}
    public Material read(InspectionProperties.Source s,String prefix) {
        try {
            int max=p.getKnowledge().getMaxFileBytes();if(max<1 || max>64*1024*1024)throw new IllegalStateException();
            byte[] bytes;var ref=new LinkedHashMap<String,Object>();ref.put("provider",s.getProvider());ref.put("sheet",s.getSheet());
            if("LOCAL_EXCEL".equals(s.getProvider())) {
                if(!"MOCK".equals(p.getMode()))throw new IllegalStateException();
                Path path=Path.of(s.getLocalPath()).toAbsolutePath().normalize();
                try(var in=Files.newInputStream(path)){bytes=in.readNBytes(max+1);}
                ref.put("file_name",path.getFileName().toString());
            } else if("MATECLAW_WIKI_EXCEL".equals(s.getProvider())) {
                var k=p.getKnowledge();
                String workspace=s.getWorkspaceId().isBlank()?k.getWorkspaceId():s.getWorkspaceId();
                String authorization=s.getAuthorization().isBlank()?k.getAuthorization():s.getAuthorization();
                if(!s.getKbId().matches("[0-9]+") || !s.getRawId().matches("[0-9]+") || !workspace.matches("[0-9]+") || authorization.isBlank())throw new IllegalStateException();
                String root="/api/v1/wiki/knowledge-bases/"+s.getKbId();
                var kb=objectData(get(s,root,2*1024*1024));
                if(!s.getKbName().isBlank() && !s.getKbName().equals(kb.get("name")))throw new IllegalStateException();
                Object rows=json.readValue(get(s,root+"/raw",4*1024*1024),Map.class).get("data");
                if(!(rows instanceof List<?> list) || list.stream().noneMatch(x -> x instanceof Map<?,?> m
                        && s.getRawId().equals(Objects.toString(m.get("id"))) && s.getKbId().equals(Objects.toString(m.get("kbId")))))throw new IllegalStateException();
                bytes=get(s,root+"/raw/"+s.getRawId()+"/download",max);
                ref.put("kb_id",s.getKbId());ref.put("raw_id",s.getRawId());ref.put("kb_name",Objects.toString(kb.get("name"),s.getKbName()));
            } else throw new IllegalStateException();
            if(bytes.length==0 || bytes.length>max)throw new IllegalStateException();
            String sha=InspectionInvocationContext.digest(bytes);ref.put("version",sha);return new Material(bytes,sha,ref);
        } catch(InterruptedException e) {Thread.currentThread().interrupt();throw unavailable(prefix);}
        catch(Exception e) {throw unavailable(prefix);}
    }
    private byte[] get(InspectionProperties.Source source,String path,int max)throws Exception {
        var k=p.getKnowledge();URI base=URI.create(source.getBaseUrl().isBlank()?k.getBaseUrl():source.getBaseUrl());
        if(!Set.of("http","https").contains(base.getScheme()) || base.getHost()==null || base.getUserInfo()!=null)throw new IllegalStateException();
        URI target=base.resolve(path);if(!Objects.equals(base.getAuthority(),target.getAuthority()))throw new IllegalStateException();
        var req=HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(k.getTimeoutSeconds()))
                .header("Authorization",source.getAuthorization().isBlank()?k.getAuthorization():source.getAuthorization())
                .header("X-Workspace-Id",source.getWorkspaceId().isBlank()?k.getWorkspaceId():source.getWorkspaceId()).GET().build();
        var res=http.send(req,HttpResponse.BodyHandlers.ofInputStream());
        try(var in=res.body()){if(res.statusCode()!=200)throw new IllegalStateException();byte[] b=in.readNBytes(max+1);if(b.length>max)throw new IllegalStateException();return b;}
    }
    @SuppressWarnings("unchecked") private Map<String,Object> objectData(byte[] b) {
        Object d=json.readValue(b,Map.class).get("data");if(!(d instanceof Map))throw new IllegalStateException();return (Map<String,Object>)d;
    }
    private static InspectionException unavailable(String p){return new InspectionException(p+"_SOURCE_UNAVAILABLE","知识库原始Excel不可读取，请检查源绑定和读取权限；未创建任务");}
}
