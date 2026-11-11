package com.szse.mcpserver.service;

import com.szse.mcpserver.config.EnterpriseProfileProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Slf4j
public class EnterpriseProfileCaseClient {
    private static final String DISCIPLINARY_PATH = "/rcsdis/caseHistory/multiNormalSearch";
    private static final String ADMINISTRATIVE_PENALTY_PATH = "/rcsapc/caseHistory/multiNormalSearch";

    private final EnterpriseProfileProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public String searchAdministrativePenaltyCases(Map<String, Object> args) {
        Map<String, Object> response =
            properties.isMockEnabled()
                ? mockAdministrativePenaltyResponse(args)
                : postJson(ADMINISTRATIVE_PENALTY_PATH, args);
        return formatAdministrativePenaltyResponse(response);
    }

    public String searchDisciplinaryActionCases(Map<String, Object> args) {
        Map<String, Object> response =
            properties.isMockEnabled()
                ? mockDisciplinaryActionResponse(args)
                : postJson(DISCIPLINARY_PATH, args);
        log.info("企业画像查询结果：{}", response);
        return formatDisciplinaryActionResponse(response);
    }

    private Map<String, Object> postJson(String path, Map<String, Object> body) {
        String authorization = stringValue(properties.getAuthorization());
        if (authorization.isBlank()) {
            throw new IllegalStateException("enterprise-profile.authorization 未配置");
        }

        try {
            HttpRequest request =
                HttpRequest.newBuilder()
                    .uri(URI.create(trimTrailingSlash(properties.getBaseUrl()) + path))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("authorization", authorization)
                    .POST(
                        HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body),
                            StandardCharsets.UTF_8))
                    .build();

            log.info("企业画像接口：{}", request);
            log.info("企业画像接口入参：{}", body);
            HttpResponse<String> response =
                httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException(
                    "企业画像接口 HTTP 状态异常：" + response.statusCode() + "，响应："
                        + response.body());
            }
            return objectMapper.readValue(response.body(), new TypeReference<>() {
            });
        } catch (IOException e) {
            throw new IllegalStateException("企业画像接口调用或响应解析失败：" + e.getMessage(), e);
        } catch (JacksonException e) {
            throw new IllegalStateException("企业画像接口调用或响应解析失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("企业画像接口调用被中断", e);
        }
    }

    private Map<String, Object> mockAdministrativePenaltyResponse(Map<String, Object> args) {
        String keyword = firstArgument(args, "keyword", "信息披露");

        Map<String, Object> firstCase = new java.util.LinkedHashMap<>();
        firstCase.put("admpunCaseId", "0cd58914328dfa6694e16d1847002d4c");
        firstCase.put("caseTitle", "中国证监会行政处罚决定书（明星电力）");
        firstCase.put("punishCompanyShortNames", "600101 明星电力");
        firstCase.put(
            "violationTypes",
            List.of(
                violationType(
                    "0059",
                    "0016",
                    "定期报告非财务信息披露违规",
                    "0001-0003-0016-0059",
                    "行政处罚违规类型-信息披露违规-定期报告信息披露违规-定期报告非财务信息披露违规"),
                violationType(
                    "0062",
                    "0017",
                    "担保事项披露违法",
                    "0001-0003-0017-0062",
                    "行政处罚违规类型-信息披露违规-临时报告披露违规-担保事项披露违法")));
        firstCase.put("penaltyTypes", List.of(penaltyType("05", "02", "罚款", 5)));
        firstCase.put("punishDate", "2007-09-24");
        firstCase.put("defenseSituation", "无申辩");
        firstCase.put("staticReconSituation", "未申请复议");
        firstCase.put("litigationSituation", "无行政诉讼");
        firstCase.put("criminalLawsuitSituation", "无刑事诉讼");
        firstCase.put("civilLawsuitSituation", "无民事诉讼");
        firstCase.put(
            "content",
            "【MOCK】围绕“"
                + keyword
                + "”检索命中：明星电力在2004年半年报、年报及2005年半年报中未按规定披露对外担保事项共计19笔，涉及金额合计55,050万元。中国证监会认定其构成未按规定披露信息的违法行为，并决定对明星电力处以40万元罚款。");
        firstCase.put("favoriteType", "CASE_HISTORY");
        firstCase.put("favorite", false);
        firstCase.put("userFavorite", null);
        firstCase.put("corrected", null);

        Map<String, Object> secondCase = new java.util.LinkedHashMap<>();
        secondCase.put("admpunCaseId", "MOCK-APC-2023-002");
        secondCase.put("caseTitle", "某公司定期报告虚假记载行政处罚案");
        secondCase.put("punishCompanyShortNames", "300001 深示例B");
        secondCase.put(
            "violationTypes",
            List.of(
                violationType(
                    "0058",
                    "0016",
                    "财务类信披违规",
                    "0001-0003-0016-0058",
                    "行政处罚违规类型-信息披露违规-定期报告信息披露违规-财务类信披违规")));
        secondCase.put(
            "penaltyTypes",
            List.of(penaltyType("05", "02", "罚款", 5),
                penaltyType("15", "03", "资格类市场禁入", 15)));
        secondCase.put("punishDate", "2023-11-03");
        secondCase.put("defenseSituation", "当事人未提出申辩");
        secondCase.put("staticReconSituation", "未申请复议");
        secondCase.put("litigationSituation", "无行政诉讼");
        secondCase.put("criminalLawsuitSituation", "无刑事诉讼");
        secondCase.put("civilLawsuitSituation", "无民事诉讼");
        secondCase.put("content",
            "【MOCK】公司年度报告存在收入确认不准确、关联交易披露不完整等问题，监管机构依法作出行政处罚。");
        secondCase.put("favoriteType", "CASE_HISTORY");
        secondCase.put("favorite", false);
        secondCase.put("userFavorite", null);
        secondCase.put("corrected", null);

        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("violationTypes", violationTypeCatalog());
        data.put("punishTypes", punishTypeCatalog());
        data.put(
            "page",
            Map.of(
                "records",
                List.of(firstCase, secondCase),
                "total",
                1988,
                "size",
                10,
                "current",
                1,
                "pages",
                199));

        Map<String, Object> response = new java.util.LinkedHashMap<>();
        response.put("path", "/sp-admpun-webapp/open/api/v1/rcsapc/caseHistory/multiNormalSearch");
        response.put("code", 200);
        response.put("data", data);
        return response;
    }

    private Map<String, Object> mockDisciplinaryActionResponse(Map<String, Object> args) {
        String keyword = firstArgument(args, "keyword", "信息披露");

        Map<String, Object> firstCase = new java.util.LinkedHashMap<>();
        firstCase.put("caseHistoryId", "MOCK-DIS-2024-001");
        firstCase.put("caseTitle", "关于对某上市公司及相关责任人的纪律处分决定");
        firstCase.put("violationTypes",
            List.of(label("信息披露违规"), label("业绩预告披露不准确")));
        firstCase.put("content",
            "【MOCK】围绕“" + keyword + "”检索命中：公司业绩预告与实际业绩差异较大且未及时修正。");
        firstCase.put("companyShortName", "深示例A");
        firstCase.put("companyCode", "000001");
        firstCase.put("boardCode", "ZSZG");
        firstCase.put("punishDate", "2024-06-21");
        firstCase.put("punishTypeNames", List.of("通报批评", "公开谴责"));
        firstCase.put("haveRelief", false);
        firstCase.put("haveHearing", false);
        firstCase.put("haveCheck", true);
        firstCase.put("professorLabels", List.of(labelName("信息披露"), labelName("业绩预告")));

        Map<String, Object> secondCase = new java.util.LinkedHashMap<>();
        secondCase.put("caseHistoryId", "MOCK-DIS-2023-002");
        secondCase.put("caseTitle", "关于对某公司控股股东减持违规的纪律处分决定");
        secondCase.put("violationTypes", List.of(label("股份减持违规"), label("承诺履行违规")));
        secondCase.put("content",
            "【MOCK】控股股东在承诺期限内违规减持股份，交易所对公司及相关责任人采取纪律处分。");
        secondCase.put("companyShortName", "深示例B");
        secondCase.put("companyCode", "300001");
        secondCase.put("boardCode", "ZSCY");
        secondCase.put("punishDate", "2023-09-12");
        secondCase.put("punishTypeNames", List.of("监管函", "通报批评"));
        secondCase.put("haveRelief", true);
        secondCase.put("haveHearing", false);
        secondCase.put("haveCheck", false);
        secondCase.put("professorLabels", List.of(labelName("股份变动"), labelName("控股股东")));

        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("violationTypes", List.of(label("信息披露违规"), label("股份减持违规")));
        data.put("punishTypes", List.of(label("通报批评"), label("公开谴责"), label("监管函")));
        data.put("page", Map.of("records", List.of(firstCase, secondCase), "total", 2));

        Map<String, Object> response = new java.util.LinkedHashMap<>();
        response.put("code", "000000");
        response.put("msg", "成功");
        response.put("data", data);
        return response;
    }

    private Map<String, Object> label(String label) {
        return Map.of("label", label);
    }

    private Map<String, Object> violationType(
        String code, String parentCode, String name, String route, String routeName) {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("violationTypeCode", code);
        result.put("parentViolationTypeCode", parentCode);
        result.put("name", name);
        result.put("alias", name);
        result.put("route", route);
        result.put("routeName", routeName);
        result.put("isLeaf", "1");
        return result;
    }

    private Map<String, Object> penaltyType(String code, String parentCode, String name, int sort) {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("punishTypeCode", code);
        result.put("parentCode", parentCode);
        result.put("isLeaf", "1");
        result.put("name", name);
        result.put("sort", sort);
        return result;
    }

    private Map<String, Object> violationTypeCatalog() {
        return Map.of(
            "totalCount",
            1988,
            "list",
            List.of(
                Map.of(
                    "id",
                    "0001",
                    "parentId",
                    "0000",
                    "label",
                    "行政处罚违规类型",
                    "alias",
                    "行政处罚违规类型",
                    "count",
                    1988,
                    "children",
                    List.of(
                        Map.of(
                            "id",
                            "0003",
                            "parentId",
                            "0001",
                            "label",
                            "信息披露违规",
                            "alias",
                            "信息披露违规",
                            "count",
                            544),
                        Map.of(
                            "id",
                            "0005",
                            "parentId",
                            "0001",
                            "label",
                            "内幕交易",
                            "alias",
                            "内幕交易",
                            "count",
                            571),
                        Map.of(
                            "id",
                            "0006",
                            "parentId",
                            "0001",
                            "label",
                            "市场操纵",
                            "alias",
                            "市场操纵",
                            "count",
                            140)))));
    }

    private Map<String, Object> punishTypeCatalog() {
        return Map.of(
            "totalCount",
            1988,
            "list",
            List.of(
                Map.of(
                    "id",
                    "02",
                    "parentId",
                    "01",
                    "label",
                    "行政处罚",
                    "count",
                    1974,
                    "children",
                    List.of(
                        Map.of(
                            "id",
                            "04",
                            "parentId",
                            "02",
                            "label",
                            "警告",
                            "count",
                            1107),
                        Map.of(
                            "id",
                            "05",
                            "parentId",
                            "02",
                            "label",
                            "罚款",
                            "count",
                            1887))),
                Map.of(
                    "id",
                    "03",
                    "parentId",
                    "01",
                    "label",
                    "市场禁入",
                    "count",
                    37,
                    "children",
                    List.of(
                        Map.of(
                            "id",
                            "15",
                            "parentId",
                            "03",
                            "label",
                            "资格类市场禁入",
                            "count",
                            37)))));
    }

    private Map<String, Object> labelName(String labelName) {
        return Map.of("labelName", labelName);
    }

    private String firstArgument(Map<String, Object> args, String key, String defaultValue) {
        if (args == null) {
            return defaultValue;
        }
        String value = stringValue(args.get(key));
        return value.isBlank() ? defaultValue : value;
    }

    private String formatAdministrativePenaltyResponse(Map<String, Object> response) {
        String error = responseError(response);
        if (!error.isBlank()) {
            return error;
        }

        List<Map<?, ?>> cases = extractCases(response);
        if (cases.isEmpty()) {
            return "未检索到相关行政处罚历史案例。";
        }

        StringBuilder result = new StringBuilder("共返回 ").append(cases.size())
            .append(" 条行政处罚历史案例。");
        int index = 1;
        for (Map<?, ?> item : cases) {
            result.append("\n\n")
                .append(index++)
                .append(". 《")
                .append(firstNonBlank(item, "caseTitle", "title"))
                .append("》");
            appendLine(result, "案例ID", firstNonBlank(item, "admpunCaseId", "caseId", "id"));
            appendLine(result, "处罚时间", firstNonBlank(item, "punishDate", "penaltyDate"));
            appendLine(
                result,
                "处罚公司",
                firstNonBlank(
                    item,
                    "punishCompanyShortNames",
                    "punishCompanyShortName",
                    "companyShortName"));
            appendLine(
                result,
                "违规类型",
                joinLabels(firstPresent(item, "violationTypes", "violationTypess")));
            appendLine(result, "处罚类型", joinLabels(item.get("penaltyTypes")));
            appendLine(result, "申辩情况", firstNonBlank(item, "defenseSituation"));
            appendLine(
                result,
                "复议情况",
                firstNonBlank(item, "staticReconSituation", "staticreconSituation"));
            appendLine(result, "行政诉讼情况", firstNonBlank(item, "litigationSituation"));
            appendLine(result, "民事诉讼情况", firstNonBlank(item, "civilLawsuitSituation"));
            appendLine(result, "刑事诉讼情况", firstNonBlank(item, "criminalLawsuitSituation"));
            appendLine(result, "内容摘要", cleanText(firstNonBlank(item, "content")));
        }
        return result.toString();
    }

    private String formatDisciplinaryActionResponse(Map<String, Object> response) {
        String error = responseError(response);
        if (!error.isBlank()) {
            return error;
        }

        List<Map<?, ?>> cases = extractCases(response);
        if (cases.isEmpty()) {
            return "未检索到相关纪律处分历史案例。";
        }

        StringBuilder result = new StringBuilder("共返回 ").append(cases.size())
            .append(" 条纪律处分历史案例。");
        int index = 1;
        for (Map<?, ?> item : cases) {
            result.append("\n\n")
                .append(index++)
                .append(". 《")
                .append(firstNonBlank(item, "caseTitle", "title"))
                .append("》");
            appendLine(result, "案例ID", firstNonBlank(item, "caseHistoryId", "caseId", "id"));
            appendLine(result, "处分时间", firstNonBlank(item, "punishDate", "penaltyDate"));
            appendLine(
                result,
                "上市公司",
                joinNonBlank(
                    firstNonBlank(item, "companyCode"),
                    firstNonBlank(item, "companyShortName")));
            appendLine(result, "违规类型", joinLabels(item.get("violationTypes")));
            appendLine(result, "处分类型", joinLabels(item.get("punishTypeNames")));
            appendLine(result, "专家标签", joinLabels(item.get("professorLabels")));
            appendLine(result, "内容摘要", cleanText(firstNonBlank(item, "content")));
        }
        return result.toString();
    }

    private String responseError(Map<String, Object> response) {
        String code = stringValue(response.get("code"));
        if (!code.isBlank()
            && !code.equals("000000")
            && !code.equals("2000")
            && !code.equals("200")) {
            return "企业画像接口调用失败：code=" + code + "，msg=" + stringValue(response.get("msg"));
        }
        return "";
    }

    private List<Map<?, ?>> extractCases(Map<String, Object> response) {
        Object data = response.get("data");
        Object page = extractPage(data);
        List<Map<?, ?>> cases = extractList(page);
        if (!cases.isEmpty()) {
            return cases;
        }
        cases = extractList(data);
        if (!cases.isEmpty()) {
            return cases;
        }
        if (data instanceof Map<?, ?> dataMap && hasCaseTitle(dataMap)) {
            return List.of(dataMap);
        }
        return List.of();
    }

    private Object extractPage(Object data) {
        if (!(data instanceof Map<?, ?> map)) {
            return data;
        }
        Object page =
            firstPresent(map, "page", "records", "list", "rows", "items", "content", "data");
        return page == null ? map : page;
    }

    private List<Map<?, ?>> extractList(Object value) {
        if (value instanceof List<?> list) {
            return mapsOnly(list);
        }
        if (value instanceof Map<?, ?> map) {
            Object nested =
                firstPresent(map, "records", "list", "rows", "items", "content", "data");
            if (nested instanceof List<?> list) {
                return mapsOnly(list);
            }
            if (hasCaseTitle(map)) {
                return List.of(map);
            }
        }
        return List.of();
    }

    private List<Map<?, ?>> mapsOnly(List<?> list) {
        List<Map<?, ?>> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                result.add(map);
            }
        }
        return result;
    }

    private boolean hasCaseTitle(Map<?, ?> map) {
        return map.containsKey("caseTitle") || map.containsKey("title");
    }

    private Object firstPresent(Map<?, ?> map, String... keys) {
        for (String key : keys) {
            if (map.containsKey(key)) {
                return map.get(key);
            }
        }
        return null;
    }

    private String firstNonBlank(Map<?, ?> map, String... keys) {
        for (String key : keys) {
            String value = stringValue(map.get(key));
            if (!value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private String joinLabels(Object value) {
        if (value instanceof List<?> list) {
            List<String> labels = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    String label =
                        firstNonBlank(map, "label", "name", "labelName", "alias", "routeName");
                    if (!label.isBlank()) {
                        labels.add(label);
                    }
                } else {
                    String text = stringValue(item);
                    if (!text.isBlank()) {
                        labels.add(text);
                    }
                }
            }
            return String.join("、", labels);
        }
        return stringValue(value);
    }

    private String joinNonBlank(String... values) {
        List<String> result = new ArrayList<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                result.add(value);
            }
        }
        return String.join(" ", result);
    }

    private void appendLine(StringBuilder result, String label, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        result.append("\n").append(label).append("：").append(value);
    }

    private String cleanText(String value) {
        return value.replaceAll("<[^>]+>", "")
            .replace("&nbsp;", " ")
            .replaceAll("\\s+", " ")
            .trim();
    }

    private String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("enterprise-profile.base-url 未配置");
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private String stringValue(Object value) {
        return value == null ? "" : Objects.toString(value, "").trim();
    }
}
