package com.szse.mcpserver.inspection.gateway;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import java.util.Map;
public interface InspectionBackend {
    default void validate(InspectionRequest request){}
    Map<String,Object> createSchedule(String id,InspectionRequest request);
    Map<String,Object> startRun(String id,InspectionRequest request);
    Map<String,Object> query(String id,InspectionInvocationContext caller,String businessUser);
    default Map<String,Object> query(String id,String businessUser){return query(id,null,businessUser);}
    default Map<String,Object> listSchedules(String businessUser,String cursor,int pageSize){throw new InspectionException("CAPABILITY_NOT_AVAILABLE","尚未配置原定时任务数据库查询");}
    default Map<String,Object> reconcile(String id,InspectionRequest request,InspectionInvocationContext caller){return query(id,caller,request.businessUserId);}
    default Map<String,Object> report(String id,InspectionInvocationContext caller,String businessUser,String format){throw new InspectionException("CAPABILITY_NOT_AVAILABLE","当前后台未接入报告读取接口");}
}
