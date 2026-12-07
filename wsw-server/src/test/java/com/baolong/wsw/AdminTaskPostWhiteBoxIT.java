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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 白盒测试（接口层）：AdminController 任务与帖子管理 5 个端点。
 *
 * <p>覆盖：管理端列表（分页/关键词/状态筛选/分页参数收敛）、任务强制下架
 * （正常下架、不存在、终态拒绝）、帖子下架（正常/重复下架/不存在）、
 * 帖子恢复（正常恢复/非下架态拒绝）、非管理员越权拦截。
 *
 * <p>与 {@link TaskDomainWhiteBoxIT} 相同：依赖本机 MySQL + 演示账号，
 * 类级 {@code @Transactional} 保证用例回滚。surefire 默认排除 *IT，
 * 需手动运行（IDEA 右键或临时去掉 exclude）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("白盒-后台管理接口：任务/帖子 5 端点")
class AdminTaskPostWhiteBoxIT {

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

    private static int code(JsonNode n) {
        return n.path("code").asInt();
    }

    private long publish(String token, String title) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("description", "白盒后台测试任务");
        body.put("type", "OTHER");
        body.put("reward", 5);
        body.put("deadline", LocalDateTime.now().plusDays(2).format(FMT));
        body.put("location", "");
        body.put("peopleNeeded", 1);
        body.put("images", List.of());
        body.put("tags", List.of("白盒"));
        JsonNode n = doPost("/tasks", token, body);
        assertEquals(0, code(n), "发布失败：" + n);
        return n.path("data").path("id").asLong();
    }

    private long createPost(String token, String title) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("content", "白盒后台测试帖子正文");
        body.put("tags", List.of("白盒"));
        JsonNode n = doPost("/posts", token, body);
        assertEquals(0, code(n), "发帖失败：" + n);
        return n.path("data").path("id").asLong();
    }

    private boolean listHas(JsonNode page, long id) {
        for (JsonNode item : page.path("data").path("list")) {
            if (item.path("id").asLong() == id) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ GET /admin/tasks

    @Test
    @DisplayName("WB-A-01 GET /admin/tasks 默认分页：page/size/list/total 结构完整")
    void adminTasksDefault() throws Exception {
        String admin = login("admin");
        JsonNode n = doGet("/admin/tasks", admin, null);
        assertEquals(0, code(n));
        assertTrue(n.path("data").has("list"));
        assertTrue(n.path("data").has("total"));
        assertEquals(1, n.path("data").path("page").asLong());
        assertEquals(10, n.path("data").path("size").asLong());
    }

    @Test
    @DisplayName("WB-A-02 GET /admin/tasks 关键词+状态筛选，状态按前端词汇回显")
    void adminTasksFilter() throws Exception {
        String admin = login("admin");
        String lin = login("linxiaoman");
        String keyword = "白盒后台筛选" + System.currentTimeMillis() % 100000;
        long id = publish(lin, keyword);

        JsonNode n = doGet("/admin/tasks", admin, Map.of(
                "keyword", keyword, "status", "OPEN", "page", "1", "size", "10"));
        assertEquals(0, code(n));
        assertTrue(listHas(n, id));
        for (JsonNode item : n.path("data").path("list")) {
            assertEquals("OPEN", item.path("status").asText());
        }
    }

    // ------------------------------------------------------------------ POST /admin/tasks/{id}/offline

    @Test
    @DisplayName("WB-A-03 POST /admin/tasks/{id}/offline 下架待接单任务：CANCELLED")
    void offlineWaitingTask() throws Exception {
        String admin = login("admin");
        String lin = login("linxiaoman");
        long id = publish(lin, "白盒后台下架任务");

        JsonNode n = doPost("/admin/tasks/" + id + "/offline", admin, Map.of("reason", "白盒下架"));
        assertEquals(0, code(n), "下架失败：" + n);

        JsonNode detail = doGet("/tasks/" + id, lin, null);
        assertEquals("CANCELLED", detail.path("data").path("status").asText());
    }

    @Test
    @DisplayName("WB-A-04 POST /admin/tasks/{id}/offline 任务不存在：40400")
    void offlineMissingTask() throws Exception {
        String admin = login("admin");
        JsonNode n = doPost("/admin/tasks/987654321/offline", admin, Map.of("reason", "不存在"));
        assertEquals(40400, code(n));
    }

    @Test
    @DisplayName("WB-A-05 POST /admin/tasks/{id}/offline 任务已终态：40901")
    void offlineFinalTask() throws Exception {
        String admin = login("admin");
        String lin = login("linxiaoman");
        long id = publish(lin, "白盒后台终态任务");
        assertEquals(0, code(doPost("/tasks/" + id + "/cancel", lin, Map.of("reason", "先取消"))));

        JsonNode n = doPost("/admin/tasks/" + id + "/offline", admin, Map.of("reason", "再下架"));
        assertEquals(40901, code(n));
    }

    // ------------------------------------------------------------------ GET /admin/posts

    @Test
    @DisplayName("WB-A-06 GET /admin/posts 默认分页：结构完整")
    void adminPostsDefault() throws Exception {
        String admin = login("admin");
        JsonNode n = doGet("/admin/posts", admin, null);
        assertEquals(0, code(n));
        assertTrue(n.path("data").has("list"));
        assertTrue(n.path("data").has("total"));
        assertEquals(1, n.path("data").path("page").asLong());
        assertEquals(10, n.path("data").path("size").asLong());
    }

    @Test
    @DisplayName("WB-A-07 GET /admin/posts 关键词+状态筛选")
    void adminPostsFilter() throws Exception {
        String admin = login("admin");
        String lin = login("linxiaoman");
        String keyword = "白盒帖子筛选" + System.currentTimeMillis() % 100000;
        long id = createPost(lin, keyword);

        JsonNode n = doGet("/admin/posts", admin, Map.of(
                "keyword", keyword, "status", "NORMAL", "page", "1", "size", "10"));
        assertEquals(0, code(n));
        assertTrue(listHas(n, id));
    }

    @Test
    @DisplayName("WB-A-14 GET /admin/posts 分页参数收敛：page<1→1，size>50→50")
    void adminPostsPagingClamp() throws Exception {
        String admin = login("admin");
        JsonNode n = doGet("/admin/posts", admin, Map.of("page", "0", "size", "100"));
        assertEquals(0, code(n));
        assertEquals(1, n.path("data").path("page").asLong());
        assertEquals(50, n.path("data").path("size").asLong());
    }

    // ------------------------------------------------------------------ POST /admin/posts/{id}/offline

    @Test
    @DisplayName("WB-A-08 POST /admin/posts/{id}/offline 正常帖子：OFFLINE 且列表可筛到")
    void offlinePost() throws Exception {
        String admin = login("admin");
        String lin = login("linxiaoman");
        String keyword = "白盒下架帖子" + System.currentTimeMillis() % 100000;
        long id = createPost(lin, keyword);

        JsonNode n = doPost("/admin/posts/" + id + "/offline", admin, Map.of("reason", "白盒下架"));
        assertEquals(0, code(n), "下架失败：" + n);

        JsonNode list = doGet("/admin/posts", admin, Map.of(
                "keyword", keyword, "status", "OFFLINE", "page", "1", "size", "10"));
        assertTrue(listHas(list, id), "下架后应能在 OFFLINE 列表查到");
    }

    @Test
    @DisplayName("WB-A-09 POST /admin/posts/{id}/offline 重复下架：40901")
    void offlinePostTwice() throws Exception {
        String admin = login("admin");
        String lin = login("linxiaoman");
        long id = createPost(lin, "白盒重复下架帖子");
        assertEquals(0, code(doPost("/admin/posts/" + id + "/offline", admin, Map.of("reason", "第一次"))));

        JsonNode n = doPost("/admin/posts/" + id + "/offline", admin, Map.of("reason", "第二次"));
        assertEquals(40901, code(n));
    }

    @Test
    @DisplayName("WB-A-12 POST /admin/posts/{id}/offline 帖子不存在：40400")
    void offlineMissingPost() throws Exception {
        String admin = login("admin");
        JsonNode n = doPost("/admin/posts/987654321/offline", admin, Map.of("reason", "不存在"));
        assertEquals(40400, code(n));
    }

    // ------------------------------------------------------------------ POST /admin/posts/{id}/restore

    @Test
    @DisplayName("WB-A-10 POST /admin/posts/{id}/restore 已下架帖子恢复：NORMAL")
    void restorePost() throws Exception {
        String admin = login("admin");
        String lin = login("linxiaoman");
        String keyword = "白盒恢复帖子" + System.currentTimeMillis() % 100000;
        long id = createPost(lin, keyword);
        assertEquals(0, code(doPost("/admin/posts/" + id + "/offline", admin, Map.of("reason", "误判下架"))));

        JsonNode n = doPost("/admin/posts/" + id + "/restore", admin, Map.of("reason", "复核恢复"));
        assertEquals(0, code(n), "恢复失败：" + n);

        JsonNode list = doGet("/admin/posts", admin, Map.of(
                "keyword", keyword, "status", "NORMAL", "page", "1", "size", "10"));
        assertTrue(listHas(list, id), "恢复后应回到 NORMAL 列表");
    }

    @Test
    @DisplayName("WB-A-11 POST /admin/posts/{id}/restore 非下架态：40901")
    void restoreNormalPost() throws Exception {
        String admin = login("admin");
        String lin = login("linxiaoman");
        long id = createPost(lin, "白盒未下架恢复");

        JsonNode n = doPost("/admin/posts/" + id + "/restore", admin, Map.of("reason", "无需恢复"));
        assertEquals(40901, code(n));
        assertTrue(n.path("message").asText().contains("已下架"));
    }

    // ------------------------------------------------------------------ 越权

    @Test
    @DisplayName("WB-A-13 普通用户访问 /admin/tasks：HTTP 403 + code 40300")
    void nonAdminForbidden() throws Exception {
        String lin = login("linxiaoman");
        MvcResult result = mvc.perform(get("/admin/tasks")
                        .header("Authorization", "Bearer " + lin))
                .andExpect(status().isForbidden())
                .andReturn();
        JsonNode n = read(result);
        assertEquals(40300, code(n));
    }
}