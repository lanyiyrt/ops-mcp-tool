package com.szse.mcpserver.inspection.model;
import java.util.*;
/** Immutable-by-convention execution snapshot. No draft state. */
public class InspectionRequest {
    public String kind,scopeId,subject,businessUserId,catalogVersion,parentTaskId;
    public List<String> moduleIds=new ArrayList<>(),inspectionItems=new ArrayList<>(),recipientEmails=new ArrayList<>();
    public List<Map<String,Object>> modules=new ArrayList<>();
    public Map<String,Object> schedule=new LinkedHashMap<>(),profileSource=new LinkedHashMap<>();
    public String recipientPolicy="TASK_CREATION_SNAPSHOT";
}