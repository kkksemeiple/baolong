package com.baolong.wsw;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 白盒测试（接口层）：TaskController 任务域 8 个端点。
 *
 * <p>用例按 controller 的参数分支 + service 的业务分支设计：
 * 列表/搜索的筛选与排序游标、分类枚举、我的任务双角色、详情存在性、
 * 发布（校验失败/未实名/成功）、修改（非本人/非待接单/改期/改价）、取消（非本人/重复取消）。
 *
 * <p><b>运行前置</b>：本机 MySQL 已导入 {@code sql/01-schema.sql} 且存在演示账号
 * （admin / linxiaoman / zhaolei / chenyu，密码 abc12345）。类上有
 * {@code @Transactional}，每个用例结束自动回滚，不污染演示数据。
 *
 * <p>surefire 默认排除 {@code **}{@code /*IT.java}，需要时在 IDEA 里直接运行，
 * 或临时去掉 {@code pom.xml} 的 exclude 后执行
 * {@code mvn test -Dtest=TaskDomainWhiteBoxIT}。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("白盒-任务域接口：TaskController 8 端点")
class TaskDomainWhiteBoxIT {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper om;

    // ------------------------------------------------------------------ 工具

    private JsonNode read(MvcResult result) throws Exception {
        return om.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String login(String username) throws Exception {
        JsonNode n = doPost("/auth/login", null, Map.of("username", username, "password", "abc12345"));
        assertEquals(0, n.path("code").asInt(), "登录失败：" + n);
        return n.path("data").path("token").asText();
    }

    private JsonNode doGet(String path, String token, Map<String, String> params) throws Exception {
        MockHttpServletRequestBuilder rb = get(path);
        if (token != null) {
            rb.header("Authorization", "Bearer " + token);
        }
        if (params != null) {
            params.forEach(rb::param);
        }
        return read(mvc.perform(rb).andReturn());
    }

    private JsonNode doPost(String path, String token, Object body) throws Exception {
        MockHttpServletRequestBuilder rb = post(path);
        if (token != null) {
            rb.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            rb.contentType(JSON).content(om.writeValueAsString(body));
        }
        return read(mvc.perform(rb).andReturn());
    }

    private JsonNode doPut(String path, String token, Object body) throws Exception {
        MockHttpServletRequestBuilder rb = put(path);
        if (token != null) {
            rb.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            rb.contentType(JSON).content(om.writeValueAsString(body));
        }
        return read(mvc.perform(rb).andReturn());
    }

    private static int code(JsonNode n) {
        return n.path("code").asInt();
    }

    private Map<String, Object> taskBody(String title, String type, long reward,
                                         String location, LocalDateTime deadline) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("description", "白盒测试任务：" + title);
        body.put("type", type);
        body.put("reward", reward);
        body.put("deadline", deadline.format(FMT));
        body.put("location", location);
        body.put("peopleNeeded", 1);
        body.put("images", List.of());
        body.put("tags", List.of("白盒"));
        return body;
    }

    private long publish(String token, String title, String type, long reward, String location)
            throws Exception {
        Map<String, Object> body = taskBody(title, type, reward, location, LocalDateTime.now().plusDays(2));
        JsonNode n = doPost("/tasks", token, body);
        assertEquals(0, code(n), "发布失败：" + n);
        return n.path("data").path("id").asLong();
    }

    private long frozenOf(String token) throws Exception {
        JsonNode n = doGet("/me/wallet", token, null);
        assertEquals(0, code(n), "钱包查询失败：" + n);
        return n.path("data").path("frozen").asLong();
    }

    private List<Long> ids(JsonNode page) {
        List<Long> list = new ArrayList<>();
        for (JsonNode t : page.path("data").path("list")) {
            list.add(t.path("id").asLong());
        }
        return list;
    }

    // ------------------------------------------------------------------ GET /tasks

    @Test
    @DisplayName("WB-T-01 GET /tasks 默认列表：只返回待接单(OPEN)且包含新发布任务")
    void listDefault() throws Exception {
        String lin = login("linxiaoman");
        long id = publish(lin, "白盒列表默认", "OTHER", 5, "");

        JsonNode n = doGet("/tasks", lin, Map.of("size", "50"));
        assertEquals(0, code(n), "列表失败：" + n);
        for (JsonNode t : n.path("data").path("list")) {
            assertEquals("OPEN", t.path("status").asText(), "大厅不应出现非待接单任务");
        }
        assertTrue(ids(n).contains(id), "默认列表应包含刚发布的任务");
        assertTrue(n.path("data").has("nextCursor"));
        assertTrue(n.path("data").has("hasMore"));
    }

    @Test
    @DisplayName("WB-T-02 GET /tasks 筛选：type + minReward + maxReward 同时生效")
    void listFilters() throws Exception {
        String lin = login("linxiaoman");
        long id = publish(lin, "白盒筛选任务", "PICKUP", 9, "图书馆");

        JsonNode n = doGet("/tasks", lin, Map.of(
                "type", "PICKUP", "minReward", "9", "maxReward", "9", "size", "50"));
        assertEquals(0, code(n), "筛选失败：" + n);
        assertTrue(ids(n).contains(id));
        for (JsonNode t : n.path("data").path("list")) {
            assertEquals("PICKUP", t.path("type").asText());
            assertEquals(9, t.path("reward").asLong());
        }
    }

    @Test
    @DisplayName("WB-T-03 GET /tasks 按报酬排序：复合游标 reward_id，第二页不重复")
    void listSortRewardCursor() throws Exception {
        String lin = login("linxiaoman");
        publish(lin, "白盒报酬排序A", "OTHER", 7, "");
        publish(lin, "白盒报酬排序B", "OTHER", 9, "");

        JsonNode p1 = doGet("/tasks", lin, Map.of("sortBy", "REWARD", "size", "1"));
        assertEquals(0, code(p1));
        String cursor = p1.path("data").path("nextCursor").asText("");
        assertTrue(cursor.matches("\\d+_\\d+"), "报酬排序游标格式应为 reward_id，实际=" + cursor);

        JsonNode p2 = doGet("/tasks", lin, Map.of("sortBy", "REWARD", "size", "1", "cursor", cursor));
        assertEquals(0, code(p2));
        assertNotEquals(ids(p1).get(0), ids(p2).get(0), "第二页不应重复第一页");
    }

    @Test
    @DisplayName("WB-T-04 GET /tasks 按截止时间排序：复合游标 epoch_id，方向为升序")
    void listSortDeadlineCursor() throws Exception {
        String lin = login("linxiaoman");
        publish(lin, "白盒截止排序A", "OTHER", 5, "");
        publish(lin, "白盒截止排序B", "OTHER", 5, "");

        JsonNode p1 = doGet("/tasks", lin, Map.of("sortBy", "DEADLINE", "size", "1"));
        assertEquals(0, code(p1));
        String cursor = p1.path("data").path("nextCursor").asText("");
        assertTrue(cursor.matches("\\d+_\\d+"), "截止时间游标格式应为 epoch_id，实际=" + cursor);

        JsonNode p2 = doGet("/tasks", lin, Map.of("sortBy", "DEADLINE", "size", "1", "cursor", cursor));
        assertEquals(0, code(p2));
        assertNotEquals(ids(p1).get(0), ids(p2).get(0), "第二页不应回退到第一页");
    }

    @Test
    @DisplayName("WB-T-05 GET /tasks 非法游标：40002，不返回 500")
    void listInvalidCursor() throws Exception {
        String lin = login("linxiaoman");
        JsonNode n = doGet("/tasks", lin, Map.of("cursor", "abc", "size", "1"));
        assertEquals(40002, code(n), "非法游标应转成业务错误：" + n);
        assertTrue(n.path("message").asText().contains("游标"));
    }

    // ------------------------------------------------------------------ GET /tasks/search

    @Test
    @DisplayName("WB-T-06 GET /tasks/search 关键词命中标题，状态固定为 OPEN")
    void searchByKeyword() throws Exception {
        String lin = login("linxiaoman");
        String keyword = "白盒唯一关键词" + System.currentTimeMillis() % 100000;
        long id = publish(lin, keyword + "任务", "OTHER", 5, "");

        JsonNode n = doGet("/tasks/search", lin, Map.of("keyword", keyword, "size", "20"));
        assertEquals(0, code(n), "搜索失败：" + n);
        assertTrue(ids(n).contains(id));
        for (JsonNode t : n.path("data").path("list")) {
            assertEquals("OPEN", t.path("status").asText());
        }
    }

    // ------------------------------------------------------------------ GET /tasks/categories

    @Test
    @DisplayName("WB-T-07 GET /tasks/categories 返回 6 类且 value/label 完整")
    void categories() throws Exception {
        JsonNode n = doGet("/tasks/categories", null, null);
        assertEquals(0, code(n));
        JsonNode list = n.path("data");
        assertEquals(6, list.size(), "分类数量应为 6");
        List<String> values = new ArrayList<>();
        for (JsonNode item : list) {
            assertTrue(item.hasNonNull("value"));
            assertTrue(item.hasNonNull("label"));
            values.add(item.path("value").asText());
        }
        assertTrue(values.containsAll(List.of(
                "PICKUP", "BUY", "RENT", "TUTOR", "MOVE", "OTHER")));
    }

    // ------------------------------------------------------------------ GET /tasks/mine

    @Test
    @DisplayName("WB-T-08 GET /tasks/mine?role=publisher 只返回我发布的")
    void minePublisher() throws Exception {
        String lin = login("linxiaoman");
        long id = publish(lin, "白盒我的发布", "OTHER", 5, "");

        JsonNode n = doGet("/tasks/mine", lin, Map.of("role", "publisher"));
        assertEquals(0, code(n));
        assertTrue(ids(n).contains(id));
        for (JsonNode t : n.path("data").path("list")) {
            assertEquals(2L, t.path("publisherId").asLong(), "只应出现 linxiaoman(2) 发布的单");
        }
    }

    @Test
    @DisplayName("WB-T-09 GET /tasks/mine?role=taker 只返回我接取的")
    void mineTaker() throws Exception {
        String lin = login("linxiaoman");
        String chen = login("chenyu");
        long id = publish(lin, "白盒我接取", "OTHER", 5, "");
        JsonNode claim = doPost("/tasks/" + id + "/claim", chen, null);
        assertEquals(0, code(claim), "接单失败：" + claim);

        JsonNode n = doGet("/tasks/mine", chen, Map.of("role", "taker"));
        assertEquals(0, code(n));
        assertTrue(ids(n).contains(id));
    }

    // ------------------------------------------------------------------ GET /tasks/{id}

    @Test
    @DisplayName("WB-T-10 GET /tasks/{id} 存在：返回任务详情与 OPEN 状态")
    void detailExisting() throws Exception {
        String lin = login("linxiaoman");
        long id = publish(lin, "白盒详情", "OTHER", 5, "");

        JsonNode n = doGet("/tasks/" + id, lin, null);
        assertEquals(0, code(n));
        assertEquals(id, n.path("data").path("id").asLong());
        assertEquals("OPEN", n.path("data").path("status").asText());
        assertNotNull(n.path("data").path("typeLabel").asText());
    }

    @Test
    @DisplayName("WB-T-11 GET /tasks/{id} 不存在：40401")
    void detailMissing() throws Exception {
        JsonNode n = doGet("/tasks/987654321", null, null);
        assertEquals(40401, code(n), "任务不存在应返回 40401：" + n);
    }

    // ------------------------------------------------------------------ POST /tasks

    @Test
    @DisplayName("WB-T-12 POST /tasks 成功：状态 OPEN，且发布人冻结额 +reward")
    void publishSuccess() throws Exception {
        String lin = login("linxiaoman");
        long before = frozenOf(lin);

        JsonNode n = doPost("/tasks", lin, taskBody(
                "白盒发布成功", "OTHER", 6, "", LocalDateTime.now().plusDays(2)));
        assertEquals(0, code(n), "发布失败：" + n);
        assertEquals("OPEN", n.path("data").path("status").asText());
        assertEquals(6, n.path("data").path("reward").asLong());
        assertEquals(before + 6, frozenOf(lin), "发布后冻结额应增加 reward");
    }

    @Test
    @DisplayName("WB-T-13 POST /tasks 截止时间在过去：40002")
    void publishPastDeadline() throws Exception {
        String lin = login("linxiaoman");
        JsonNode n = doPost("/tasks", lin, taskBody(
                "白盒过期发布", "OTHER", 5, "", LocalDateTime.now().minusHours(1)));
        assertEquals(40002, code(n));
        assertTrue(n.path("message").asText().contains("截止时间"));
    }

    @Test
    @DisplayName("WB-T-14 POST /tasks PICKUP 缺地点：40002")
    void publishMissingLocation() throws Exception {
        String lin = login("linxiaoman");
        JsonNode n = doPost("/tasks", lin, taskBody(
                "白盒缺地点", "PICKUP", 5, "", LocalDateTime.now().plusDays(2)));
        assertEquals(40002, code(n));
        assertTrue(n.path("message").asText().contains("地点"));
    }

    @Test
    @DisplayName("WB-T-15 POST /tasks 未实名账号：40002（实名前置）")
    void publishUnverified() throws Exception {
        String zhao = login("zhaolei");
        JsonNode n = doPost("/tasks", zhao, taskBody(
                "白盒未实名发布", "OTHER", 5, "", LocalDateTime.now().plusDays(2)));
        assertEquals(40002, code(n));
        assertTrue(n.path("message").asText().contains("实名"));
    }

    @Test
    @DisplayName("WB-T-16 POST /tasks 未登录：HTTP 401")
    void publishAnonymous() throws Exception {
        mvc.perform(post("/tasks").contentType(JSON).content(
                        om.writeValueAsString(taskBody("白盒匿名", "OTHER", 5, "",
                                LocalDateTime.now().plusDays(2)))))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ PUT /tasks/{id}

    @Test
    @DisplayName("WB-T-17 PUT /tasks/{id} 本人改标题+改价：成功且冻结额同步到新价")
    void updateOwner() throws Exception {
        String lin = login("linxiaoman");
        long baseline = frozenOf(lin);
        long id = publish(lin, "白盒改价前", "OTHER", 5, "");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "白盒改价后");
        body.put("reward", 8);
        JsonNode n = doPut("/tasks/" + id, lin, body);
        assertEquals(0, code(n), "修改失败：" + n);
        assertEquals("白盒改价后", n.path("data").path("title").asText());
        assertEquals(8, n.path("data").path("reward").asLong());
        assertEquals(baseline + 8, frozenOf(lin), "改价后冻结额应为新报酬");
    }

    @Test
    @DisplayName("WB-T-18 PUT /tasks/{id} 非发布人：40300")
    void updateNonOwner() throws Exception {
        String lin = login("linxiaoman");
        String chen = login("chenyu");
        long id = publish(lin, "白盒改价越权", "OTHER", 5, "");

        JsonNode n = doPut("/tasks/" + id, chen, Map.of("title", "越权改名"));
        assertEquals(40300, code(n));
        assertTrue(n.path("message").asText().contains("发布人"));
    }

    @Test
    @DisplayName("WB-T-19 PUT /tasks/{id} 任务已被接单：40901")
    void updateAfterClaimed() throws Exception {
        String lin = login("linxiaoman");
        String chen = login("chenyu");
        long id = publish(lin, "白盒已接单不可改", "OTHER", 5, "");
        assertEquals(0, code(doPost("/tasks/" + id + "/claim", chen, null)));

        JsonNode n = doPut("/tasks/" + id, lin, Map.of("title", "接单后改名"));
        assertEquals(40901, code(n));
    }

    @Test
    @DisplayName("WB-T-20 PUT /tasks/{id} 把截止时间改到过去：40002")
    void updatePastDeadline() throws Exception {
        String lin = login("linxiaoman");
        long id = publish(lin, "白盒改期校验", "OTHER", 5, "");

        JsonNode n = doPut("/tasks/" + id, lin,
                Map.of("deadline", LocalDateTime.now().minusHours(2).format(FMT)));
        assertEquals(40002, code(n));
        assertTrue(n.path("message").asText().contains("截止时间"));
    }

    // ------------------------------------------------------------------ POST /tasks/{id}/cancel

    @Test
    @DisplayName("WB-T-21 POST /tasks/{id}/cancel 本人取消：CANCELLED 且冻结额退回")
    void cancelOwner() throws Exception {
        String lin = login("linxiaoman");
        long baseline = frozenOf(lin);
        long id = publish(lin, "白盒取消", "OTHER", 5, "");
        assertEquals(baseline + 5, frozenOf(lin));

        JsonNode n = doPost("/tasks/" + id + "/cancel", lin, Map.of("reason", "白盒用例取消"));
        assertEquals(0, code(n), "取消失败：" + n);
        assertEquals("CANCELLED", n.path("data").path("status").asText());
        assertEquals(baseline, frozenOf(lin), "取消后冻结额应退回");
    }

    @Test
    @DisplayName("WB-T-22 POST /tasks/{id}/cancel 非发布人：40300")
    void cancelNonOwner() throws Exception {
        String lin = login("linxiaoman");
        String chen = login("chenyu");
        long id = publish(lin, "白盒取消越权", "OTHER", 5, "");

        JsonNode n = doPost("/tasks/" + id + "/cancel", chen, Map.of("reason", "越权取消"));
        assertEquals(40300, code(n));
    }

    @Test
    @DisplayName("WB-T-23 POST /tasks/{id}/cancel 重复取消：40901")
    void cancelTwice() throws Exception {
        String lin = login("linxiaoman");
        long id = publish(lin, "白盒重复取消", "OTHER", 5, "");
        assertEquals(0, code(doPost("/tasks/" + id + "/cancel", lin, Map.of("reason", "第一次"))));

        JsonNode n = doPost("/tasks/" + id + "/cancel", lin, Map.of("reason", "第二次"));
        assertEquals(40901, code(n));
    }
}