package com.szse.mcpserver.inspection.gateway;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import java.util.Map;

/** Semantic boundary for a synthetic collector or a reviewed real script/HTTP adapter. */
public interface ScriptCapabilityAdapter {
    String kind();
    Map<String,Object> collect(InspectionProperties.Item item, Map<String,Object> parameters);
}
