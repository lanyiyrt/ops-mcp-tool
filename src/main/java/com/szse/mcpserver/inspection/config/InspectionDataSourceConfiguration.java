package com.szse.mcpserver.inspection.config;
import com.zaxxer.hikari.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import com.szse.mcpserver.inspection.gateway.*;
import com.szse.mcpserver.inspection.knowledge.*;
import com.szse.mcpserver.inspection.repository.InspectionStore;
import com.szse.mcpserver.inspection.service.*;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.net.http.HttpClient;

@Configuration(proxyBeanMethods=false) @ConditionalOnProperty(name="inspection.enabled",havingValue="true")
public class InspectionDataSourceConfiguration {
    @Bean @ConditionalOnExpression("'${inspection.api-version:4}' != '4'")
    KnowledgeWorkbookSource knowledgeWorkbookSource(InspectionProperties p,HttpClient http,ObjectMapper json){return new KnowledgeWorkbookSource(p,http,json);}
    @Bean @ConditionalOnExpression("'${inspection.api-version:4}' != '4'")
    InspectionCatalog inspectionCatalog(InspectionProperties p,KnowledgeWorkbookSource source){return new InspectionCatalog(p,source);}
    @Bean @ConditionalOnExpression("'${inspection.api-version:4}' != '4'")
    InspectionUserProfileProvider inspectionUserProfileProvider(InspectionProperties p,KnowledgeWorkbookSource source){return new InspectionUserProfileProvider(p,source);}
    @Bean InspectionService inspectionService(InspectionProperties p,ObjectProvider<InspectionStore> store,ObjectProvider<InspectionCatalog> catalog,ObjectProvider<InspectionUserProfileProvider> profiles,InspectionBackend backend,ObjectMapper json){
        return p.getApiVersion()==4?new InspectionService(p,backend):new InspectionService(p,store.getIfAvailable(),catalog.getObject(),profiles.getObject(),backend,json);
    }
    @Bean InspectionBackend inspectionBackend(InspectionProperties p,ObjectMapper json,HttpClient http,@Qualifier("inspectionDataSource")ObjectProvider<DataSource> source,@Qualifier("legacyInspectionDataSource")ObjectProvider<DataSource> legacy) {
        if(!"MOCK".equals(p.getMode()))return new LegacyInspectionBackend(p,legacy.getIfAvailable(),json,http);
        return p.getApiVersion()>=3?new TimedMockInspectionBackend(p,source.getObject(),json):new MockInspectionBackend(p,source.getObject(),json);
    }
    @Bean(name="inspectionDataSource",destroyMethod="close")
    @ConditionalOnExpression("'${inspection.mode:MOCK}' == 'MOCK' || '${inspection.api-version:4}' == '2'")
    HikariDataSource inspectionDataSource(InspectionProperties p) {
        if(p.getJdbcUrl().isBlank()||!java.util.Set.of("MOCK","LIVE").contains(p.getMode()))throw new IllegalStateException("inspection.jdbc-url and mode are required");
        var source=dataSource(p.getJdbcUrl(),p.getJdbcUsername(),p.getJdbcPassword(),p.getJdbcDriver(),"inspection");
        try {
            var jdbc=new JdbcTemplate(source);
            if(p.getJdbcUrl().startsWith("jdbc:h2:")) {
                boolean old=jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME)='ops_inspection_active_slot'",Integer.class)>0;
                if(old)throw new IllegalStateException("V1 schema detected: use a separate V3 mock database");
                boolean v2=jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME)='ops_inspection_submission'",Integer.class)>0;
                if(v2&&p.getApiVersion()>=3)throw new IllegalStateException("V2 database detected: use a separate new mock database; old data was not modified");
            }
            if(p.isInitializeMockSchema()) {
                if(!"MOCK".equals(p.getMode())||!p.getJdbcUrl().startsWith("jdbc:h2:"))throw new IllegalStateException("Automatic schema creation is restricted to MOCK H2");
                new ResourceDatabasePopulator(new ClassPathResource(p.getApiVersion()>=3?"inspection/db/h2-mock-v3.sql":"inspection/db/h2-mock.sql")).execute(source);
            }
            return source;
        }catch(RuntimeException e){source.close();throw e;}
    }
    @Bean(name="legacyInspectionDataSource",destroyMethod="close")
    @ConditionalOnProperty(name="inspection.legacy.schedule-contract-verified",havingValue="true")
    HikariDataSource legacyInspectionDataSource(InspectionProperties p) {
        if(!"LIVE".equals(p.getMode())||!p.getLegacy().isContractVerified()||!p.getLegacy().isMultiRecipientVerified())throw new IllegalStateException("Real schedule source requires verified LIVE contracts");
        var l=p.getLegacy();return dataSource(l.getJdbcUrl(),l.getJdbcUsername(),l.getJdbcPassword(),l.getJdbcDriver(),"inspection-legacy");
    }
    private static HikariDataSource dataSource(String url,String user,String password,String driver,String name){var c=new HikariConfig();c.setJdbcUrl(url);c.setUsername(user);c.setPassword(password);c.setMaximumPoolSize(4);c.setPoolName(name);if(!driver.isBlank())c.setDriverClassName(driver);return new HikariDataSource(c);}
}
