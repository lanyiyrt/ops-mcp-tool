package com.szse.mcpserver.inspection.mock;
import com.szse.mcpserver.inspection.model.InspectionRequest;
import java.util.*;
public class MockJob {
    public String id,kind,parentPlanId,createdAt;
    public String stage="MOCK_ACCEPTED";
    public InspectionRequest request;
    public List<Map<String,Object>> results=new ArrayList<>(),artifacts=new ArrayList<>(),deliveryResults=new ArrayList<>();
    public Map<String,Object> analysis=new LinkedHashMap<>();
    public boolean reportReady;
    public boolean legacyReadOnly;
}
