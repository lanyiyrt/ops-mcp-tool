package com.szse.mcpserver.inspection.mock;

import com.szse.mcpserver.inspection.model.InspectionException;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import tools.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Real local artifacts containing only explicitly labelled synthetic observations. */
public class MockReportFiles {
    private final Path root;
    private final ObjectMapper json;
    public MockReportFiles(String root, ObjectMapper json) {this.root=Path.of(root).toAbsolutePath().normalize();this.json=json;}
    public List<Map<String,Object>> create(MockJob job) {
        try {
            Path dir=directory(job.id);
            var report=Map.of("task_id",job.id,"mock",true,"data_origin","SYNTHETIC_FIXTURE",
                    "ai_model_called",false,"analysis",job.analysis,"results",job.results);
            byte[] data=json.writeValueAsBytes(report);
            byte[] html=html(job).getBytes(StandardCharsets.UTF_8);
            atomicWrite(dir.resolve("result.json"),data);
            atomicWrite(dir.resolve("report.html"),html);
            var manifest=Map.of("task_id",job.id,"mock",true,"real_email_sent",false,
                    "files",List.of(metadata("report.html",html),metadata("result.json",data)));
            byte[] manifestBytes=json.writeValueAsBytes(manifest);
            atomicWrite(dir.resolve("manifest.json"),manifestBytes);
            var bytes=new ByteArrayOutputStream();
            try (var tar=new TarArchiveOutputStream(new GZIPOutputStream(bytes))) {
                entry(tar,"report.html",html);entry(tar,"result.json",data);entry(tar,"manifest.json",manifestBytes);
            }
            atomicWrite(dir.resolve("report.tar.gz"),bytes.toByteArray());
            return List.of(metadata("report.html",html),metadata("result.json",data),
                    metadata("manifest.json",manifestBytes),metadata("report.tar.gz",bytes.toByteArray()));
        } catch (IOException e) {throw new InspectionException("DEPENDENCY_UNAVAILABLE","模拟报告文件写入失败");}
    }
    public String read(String id,String format,String expectedSha256) {
        try {
            Path file=directory(id).resolve("HTML".equals(format)?"report.html":"result.json");
            if (Files.isSymbolicLink(file) || Files.size(file)>256*1024) {
                throw new InspectionException("REPORT_NOT_AVAILABLE","报告文件不可读取或超过大小限制");
            }
            byte[] bytes=Files.readAllBytes(file);
            if (!Objects.equals(expectedSha256,metadata(file.getFileName().toString(),bytes).get("sha256"))) {
                throw new InspectionException("REPORT_INTEGRITY_FAILED","模拟报告文件完整性校验失败");
            }
            return new String(bytes,StandardCharsets.UTF_8);
        } catch (IOException e) {throw new InspectionException("REPORT_NOT_AVAILABLE","模拟报告文件不存在或不可读取");}
    }
    private Path directory(String id) throws IOException {
        if (id==null || !id.matches("[A-Za-z0-9_-]{1,64}")) throw new InspectionException("INVALID_REPORT_ID","无效的报告编号");
        Files.createDirectories(root);
        Path dir=root.resolve(id).normalize();
        Files.createDirectories(dir);
        if (!dir.toRealPath().startsWith(root.toRealPath())) throw new InspectionException("INVALID_REPORT_ID","报告目录越界");
        return dir;
    }
    private static void atomicWrite(Path path,byte[] bytes) throws IOException {
        Path tmp=Files.createTempFile(path.getParent(),".inspection-",".tmp");
        try {
            Files.write(tmp,bytes);
            try {Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch (AtomicMoveNotSupportedException e) {Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING);}
        } finally {Files.deleteIfExists(tmp);}
    }
    private static void entry(TarArchiveOutputStream tar,String name,byte[] bytes) throws IOException {
        var entry=new TarArchiveEntry(name);entry.setSize(bytes.length);
        tar.putArchiveEntry(entry);tar.write(bytes);tar.closeArchiveEntry();
    }
    private static Map<String,Object> metadata(String name,byte[] bytes) {
        try {return Map.of("name",name,"bytes",bytes.length,"sha256",HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes)),"mock",true);}
        catch (java.security.NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }
    private String html(MockJob job) {
        String rows=job.results.stream().map(r -> "<tr><td>"+escape(r.get("item_name"))+"</td><td>"
                +escape(r.get("executor"))+"</td><td><pre>"+escape(json.writeValueAsString(r.get("details")))+"</pre></td></tr>")
                .reduce("",String::concat);
        return "<!doctype html><html lang=\"zh-CN\"><meta charset=\"UTF-8\"><title>Mock巡检报告</title>"
                +"<style>body{font:16px sans-serif;max-width:1100px;margin:32px auto}table{border-collapse:collapse;width:100%}"
                +"td,th{border:1px solid #ccc;padding:12px;text-align:left}pre{white-space:pre-wrap;word-break:break-word}</style>"
                +"<h1>模拟巡检报告 / MOCK</h1><p>所有测量均为合成样例，未连接服务器、数据库或证书地址；未调用真实AI模型，未发送邮件。</p>"
                +"<p>任务："+escape(job.id)+"</p><p>模拟分析："+escape(json.writeValueAsString(job.analysis))+"</p>"
                +"<table><tr><th>巡检项</th><th>能力</th><th>模拟数据</th></tr>"+rows+"</table></html>";
    }
    private static String escape(Object v) {
        return Objects.toString(v,"").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
                .replace("\"","&quot;").replace("'","&#39;");
    }
}
