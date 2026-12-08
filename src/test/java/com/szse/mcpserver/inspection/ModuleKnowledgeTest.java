package com.szse.mcpserver.inspection;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
class ModuleKnowledgeTest {
    @TempDir Path root;InspectionServiceTest.Harness h;
    @BeforeEach void setup()throws Exception{h=new InspectionServiceTest.Harness(root);}
    @Test void pagingCollectsAllSixtyAndAllModulesCreateOneGenericExecution() {
        var ids=new ArrayList<String>();String cursor="";String version=null;
        do {var a=new LinkedHashMap<String,Object>();a.put("page_size",20);if(!cursor.isEmpty())a.put("cursor",cursor);var r=h.call("list_inspection_items",a);if(version!=null)assertThat(r.data().get("catalog_version")).isEqualTo(version);version=r.data().get("catalog_version").toString();for(var m:(List<Map<String,Object>>)r.data().get("items"))ids.add(m.get("module_id").toString());cursor=r.data().get("next_cursor").toString();}while(!cursor.isEmpty());
        assertThat(ids).hasSize(60).doesNotHaveDuplicates();var run=h.call("start_inspection",Map.of("request_id",UUID.randomUUID().toString(),"module_ids",ids,"catalog_version",version));assertThat((List<?>)h.receipt(run).get("inspection_items")).hasSize(60);
    }
    @Test void realAnswerChangeInvalidatesOldVersionAndNewRequestUsesNewAnswer()throws Exception {
        var args=h.request("SUBDB");Path file=Path.of(h.p.getModules().getLocalPath());
        try(var in=Files.newInputStream(file);var w=new org.apache.poi.xssf.usermodel.XSSFWorkbook(in)){w.getSheet("Sheet1").getRow(8).getCell(1).setCellValue("新SUBDB模块");try(var out=Files.newOutputStream(file)){w.write(out);}}
        assertThatThrownBy(()->h.call("start_inspection",args)).hasMessageContaining("目录");var result=h.call("start_inspection",h.request("SUBDB"));assertThat(h.receipt(result).get("inspection_items")).isEqualTo(List.of("新SUBDB模块"));
    }
    @Test void aliasesSharingAnswerAreDeduplicatedButRepeatedQuestionIsRejected()throws Exception {
        Path file=Path.of(h.p.getModules().getLocalPath());
        try(var w=new org.apache.poi.xssf.usermodel.XSSFWorkbook()){var s=w.createSheet("Sheet1");String[][] rows={{"问题","答案"},{"alias1","模块A"},{"alias2","模块A"}};for(int i=0;i<rows.length;i++){var r=s.createRow(i);r.createCell(0).setCellValue(rows[i][0]);r.createCell(1).setCellValue(rows[i][1]);}try(var out=Files.newOutputStream(file)){w.write(out);}}
        var result=h.call("start_inspection",h.request("alias1","alias2"));assertThat(h.receipt(result).get("inspection_items")).isEqualTo(List.of("模块A"));
        try(var in=Files.newInputStream(file);var w=new org.apache.poi.xssf.usermodel.XSSFWorkbook(in)){w.getSheet("Sheet1").getRow(2).getCell(0).setCellValue("alias1");try(var out=Files.newOutputStream(file)){w.write(out);}}
        assertThatThrownBy(()->h.catalog.read(h.p.getSubjects().getFirst())).hasMessageContaining("重复");
    }
    @Test void completeExistingTaskStillQueriesWhenKnowledgeSourcesAreUnavailable()throws Exception {
        String task=h.run("Redis");Files.delete(h.users);Files.delete(Path.of(h.p.getModules().getLocalPath()));assertThat(h.receipt(h.call("get_inspection_task",Map.of("task_id",task))).get("status")).isEqualTo("MOCK_COLLECTING");
    }
}