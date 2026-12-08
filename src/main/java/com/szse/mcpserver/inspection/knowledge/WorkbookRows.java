package com.szse.mcpserver.inspection.knowledge;
import com.szse.mcpserver.inspection.model.InspectionException;
import org.apache.poi.ss.usermodel.*;
import java.io.ByteArrayInputStream;
import java.util.*;

/** Typed parsing only; no formula evaluation or external link traversal. */
public final class WorkbookRows {
    private WorkbookRows(){}
    public record Row(int number,Map<String,String> values){}
    public static List<Row> read(KnowledgeWorkbookSource.Material m,String sheetName,List<String> required,List<String> optional,int maxRows,String prefix) {
        try(var book=WorkbookFactory.create(new ByteArrayInputStream(m.bytes()))) {
            Sheet sheet=book.getSheet(sheetName);if(sheet==null || maxRows<1 || sheet.getLastRowNum()>maxRows)throw new IllegalArgumentException();
            var header=sheet.getRow(0);if(header==null)throw new IllegalArgumentException();
            var columns=new LinkedHashMap<String,Integer>();
            for(Cell c:header){String n=text(c,false).strip();if(!n.isEmpty() && columns.put(n,c.getColumnIndex())!=null)throw new IllegalArgumentException();}
            if(!columns.keySet().containsAll(required))throw new IllegalArgumentException();
            var selected=new ArrayList<>(required);for(String n:optional)if(columns.containsKey(n))selected.add(n);
            var rows=new ArrayList<Row>();
            for(int i=1;i<=sheet.getLastRowNum();i++) {
                var row=sheet.getRow(i);if(row==null)continue;var values=new LinkedHashMap<String,String>();
                for(String n:selected)values.put(n,text(row.getCell(columns.get(n)),optional.contains(n)));
                if(values.values().stream().allMatch(String::isBlank))continue;rows.add(new Row(i+1,values));
            }
            return rows;
        }catch(Exception e){throw new InspectionException(prefix+"_FORMAT_INVALID","Excel工作表、表头或字段格式不合法；账号和文本字段不能使用公式或数字单元格");}
    }
    private static String text(Cell c,boolean bool) {
        if(c==null || c.getCellType()==CellType.BLANK)return "";
        if(c.getCellType()==CellType.STRING)return c.getStringCellValue();
        if(bool && c.getCellType()==CellType.BOOLEAN)return Boolean.toString(c.getBooleanCellValue());
        throw new IllegalArgumentException();
    }
}
