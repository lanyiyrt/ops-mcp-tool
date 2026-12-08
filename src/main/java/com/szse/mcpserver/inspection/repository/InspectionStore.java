package com.szse.mcpserver.inspection.repository;
import com.szse.mcpserver.inspection.model.InspectionRequest;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import java.util.*;
import java.util.function.Supplier;
public interface InspectionStore {
    <T>T transaction(Supplier<T> action);
    Map<String,Object> byRequest(InspectionInvocationContext c,String requestId);
    Map<String,Object> task(InspectionInvocationContext c,String taskId);
    List<Map<String,Object>> tasks(InspectionInvocationContext c);
    void reserve(InspectionInvocationContext c,String requestId,String hash,String taskId,String operation,InspectionRequest snapshot);
    void finish(String taskId,String state,Map<String,Object> receipt);
}