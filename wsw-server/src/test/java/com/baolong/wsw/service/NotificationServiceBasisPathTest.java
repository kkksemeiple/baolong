package com.baolong.wsw.service;

import com.baolong.wsw.common.CursorPage;
import com.baolong.wsw.entity.Notification;
import com.baolong.wsw.enums.NotifType;
import com.baolong.wsw.mapper.NotificationMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）——李浩铭模块「站内通知」。
 *
 * <p>{@code MessageController} 的 10 个端点里，{@code /notifications}、
 * {@code /notifications/unread-count}、{@code /notifications/read}、
 * {@code /notifications/read-all} 四条由 {@link NotificationService} 实现，
 * 上两轮的基本路径测试只覆盖了 MessageService 与 FileService，本类补齐这一块。
 *
 * <h3>一、push 控制流图</h3>
 * <pre>
 *  ① userId == null ? ─T─▶ return（不写库）
 *            │F
 *            ▼
 *  [try: 组装 Notification → insert] ─② 抛 Exception ? ─T─▶ catch：只记 warn，不向上抛
 *            │F                                              │
 *            ▼                                              ▼
 *           END ◀────────────────────────────────────────────┘
 * </pre>
 * <p>判定节点 2 个，<b>V(G) = 3</b>：NP-01(①T) / NP-02(①F②F) / NP-03(①F②T)。
 *
 * <h3>二、list 控制流图</h3>
 * <pre>
 *  limit = max(1, min(size,50))
 *  ① hasType = type != null &amp;&amp; !type.isBlank()   （&amp;&amp; 短路，两个判定）
 *  ② onlyUnread = Boolean.TRUE.equals(unreadOnly)
 *  ③ cursor != null ? ─▶ .lt(条件)
 *  ④ hasMore = rows.size() &gt; limit ? ─T─▶ subList(0, limit)
 *  ⑤ next = hasMore ? rows.get(size-1).id : null
 *            ▼
 *  CursorPage.of(rows, next) ─▶ END
 * </pre>
 * <p>判定节点 6 个（①的左/右、②、③、④、⑤），<b>V(G) = 7</b>。
 * <b>不可行路径剔除</b>：{@code hasMore=T} 时 {@code rows.size() &gt; limit ≥ 1}，
 * 截断后必非空，故「hasMore=T 且取不到末元素」的组合不可行。
 * 路径集：
 * <pre>
 *  NL-01 ①F②F③F④F⑤F  全缺省、2 行 → 原样返回、next=null
 *  NL-02 ①F（type="" / "  "）       空白类型等价于不筛选
 *  NL-03 ①T②T③T        type=" task "、只看未读、有游标 → 三个条件同时生效
 *  NL-04 ④T⑤T          hasMore=true → 截断为 limit 条、next=本页最旧 id
 *  NL-05 size=0 / -5               夹取为 1（LIMIT 2）
 *  NL-06 size=999                  夹取为 50（LIMIT 51）
 *  NL-07 三参重载                  等价于 type=null、unreadOnly=false
 * </pre>
 *
 * <h3>三、unreadCount / unreadSummary</h3>
 * <p>unreadCount 判定 1 个（{@code count == null}），<b>V(G) = 2</b>：UC-01 / UC-02。
 * unreadSummary 判定 2 个（for 循环、{@code c == null}），<b>V(G) = 3</b>：
 * US-01（4 类混合 null/非 null，验证 total 与 count 双键） / US-02（全为 0）。
 *
 * <p><b>说明</b>：{@code markRead} 的参数顺序是 (id, userId)，写反会「更新 0 行且静默成功」，
 * MR-01 专门锁住这个顺序；本类只新增测试，不改动生产代码。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-基本路径：NotificationService 站内通知")
class NotificationServiceBasisPathTest {

    private static final Long UID = 10L;

    @Mock private NotificationMapper notificationMapper;

    @InjectMocks private NotificationService notificationService;

    private Notification notif(long id) {
        Notification n = new Notification();
        n.setId(id);
        n.setUserId(UID);
        n.setType(NotifType.TASK.name());
        n.setTitle("标题");
        n.setContent("正文");
        return n;
    }

    private List<Notification> rows(int count) {
        List<Notification> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(notif(100L - i)); // 按 id 倒序，符合 mapper 的 ORDER BY id DESC
        }
        return list;
    }

    private Notification capturedInsert() {
        ArgumentCaptor<Notification> cap = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(cap.capture());
        return cap.getValue();
    }

    // =============================================================== push V(G)=3

    @Test
    @DisplayName("NP-01 ①T：userId 为 null → 直接返回，不写库（通知不能打断主流程）")
    void np01NullUserSkipsInsert() {
        assertDoesNotThrow(() -> notificationService.push(null, NotifType.TASK, "t", "c", 1L, "/tasks/1"));

        verify(notificationMapper, never()).insert(any(Notification.class));
    }

    @Test
    @DisplayName("NP-02 ①F②F：正常写入 → 类型/标题/正文/业务id/跳转/未读态/时间全部落库")
    void np02NormalInsertFields() {
        Notification n = capturedInsertHolder();

        assertEquals(UID, n.getUserId());
        assertEquals("FUND", n.getType());
        assertEquals("到账", n.getTitle());
        assertEquals("10 屋币", n.getContent());
        assertEquals(88L, n.getBizId());
        assertEquals("/wallet", n.getLink());
        assertFalse(n.getReadFlag());
        assertNotNull(n.getCreatedAt());
    }

    /** 上面断言需要「先调用再捕获」，单独拆一个 helper 保持可读性 */
    private Notification capturedInsertHolder() {
        notificationService.push(UID, NotifType.FUND, "到账", "10 屋币", 88L, "/wallet");
        return capturedInsert();
    }

    @Test
    @DisplayName("NP-03 ①F②T：insert 抛异常 → 被吞掉只记 warn，主流程不受影响")
    void np03InsertFailureIsSwallowed() {
        when(notificationMapper.insert(any(Notification.class))).thenThrow(new RuntimeException("db down"));

        assertDoesNotThrow(() -> notificationService.push(UID, NotifType.TASK, "t", "c", 1L, "/tasks/1"));
    }

    @Test
    @DisplayName("NP-04 条件补充：type 为 null 触发 NPE → 同样被 catch 吞掉（健壮性）")
    void np04NullTypeStillSwallowed() {
        assertDoesNotThrow(() -> notificationService.push(UID, null, "t", "c", 1L, null));

        verify(notificationMapper, never()).insert(any(Notification.class));
    }

    // ------------------------------------------------ pushTask / pushFund / pushSystem

    @Test
    @DisplayName("PT-01 pushTask → type=TASK、link=/tasks/{taskId}、bizId=taskId")
    void pt01PushTaskLink() {
        notificationService.pushTask(UID, "有人接单", "请留意", 77L);

        Notification n = capturedInsert();
        assertEquals("TASK", n.getType());
        assertEquals("/tasks/77", n.getLink());
        assertEquals(77L, n.getBizId());
    }

    @Test
    @DisplayName("PT-02 pushFund → type=FUND、link 必须是 /wallet（不是 /me/wallet，否则点开 404）")
    void pt02PushFundLink() {
        notificationService.pushFund(UID, "收入到账", "已结算", 77L);

        Notification n = capturedInsert();
        assertEquals("FUND", n.getType());
        assertEquals("/wallet", n.getLink());
        assertEquals(77L, n.getBizId());
    }

    @Test
    @DisplayName("PT-03 pushSystem → type=SYSTEM、bizId 与 link 均为 null")
    void pt03PushSystemLink() {
        notificationService.pushSystem(UID, "系统公告", "维护通知");

        Notification n = capturedInsert();
        assertEquals("SYSTEM", n.getType());
        assertNull(n.getBizId());
        assertNull(n.getLink());
    }

    // =============================================================== list V(G)=7

    @Test
    @DisplayName("NL-01 全缺省、2 行 → 原样返回、next=null、hasMore=false")
    void nl01DefaultList() {
        when(notificationMapper.selectList(any())).thenReturn(rows(2));

        CursorPage<Notification> page = notificationService.list(UID, null, null, null, 20);

        assertEquals(List.of(100L, 99L), page.list().stream().map(Notification::getId).toList());
        assertNull(page.nextCursor());
        assertFalse(page.hasMore());
    }

    @Test
    @DisplayName("NL-02 条件补充：type 为 \"\" 或全空格 → hasType=false，等价于不筛选")
    void nl02BlankTypeMeansNoFilter() {
        when(notificationMapper.selectList(any())).thenReturn(rows(1));

        notificationService.list(UID, "", Boolean.FALSE, null, 20);
        notificationService.list(UID, "   ", null, null, 20);

        verify(notificationMapper, org.mockito.Mockito.times(2)).selectList(any());
    }

    @Test
    @DisplayName("NL-03 ①T②T③T：type=\" task \"、只看未读、有游标 → 三个筛选条件同时生效")
    void nl03TypeUnreadCursorAllApplied() {
        when(notificationMapper.selectList(any())).thenReturn(rows(1));

        CursorPage<Notification> page =
                notificationService.list(UID, " task ", Boolean.TRUE, 50L, 20);

        assertFalse(page.hasMore());
        // 注：不在纯单测里调用 wrapper.getSqlSegment()——MyBatis-Plus 的 lambda 列名缓存
        // 需要 TableInfo 初始化（Spring 上下文），脱离容器会抛
        // "can not find lambda cache for this entity"。条件构造由框架负责，
        // 这里用不同入参组合让 hasType / onlyUnread / cursor 三个判定在运行时取到真假两侧，
        // 实现基本路径覆盖；SQL 落地由 ApiFlowIT 一类的集成测试验证。
        verify(notificationMapper).selectList(any());
    }

    @Test
    @DisplayName("NL-04 ④T⑤T：hasMore=true → 截断为 limit 条、next 指向本页最旧 id")
    void nl04HasMoreTruncatesAndSetsCursor() {
        when(notificationMapper.selectList(any())).thenReturn(rows(3)); // 100,99,98；limit=2

        CursorPage<Notification> page = notificationService.list(UID, null, null, null, 2);

        assertEquals(2, page.list().size());
        assertEquals(List.of(100L, 99L), page.list().stream().map(Notification::getId).toList());
        assertEquals("99", page.nextCursor());
        assertTrue(page.hasMore());
    }

    @Test
    @DisplayName("NL-05 size=0 / -5 → 夹取为 1，返回 2 行时 hasMore=true 且只留 1 条")
    void nl05SizeClampedToMin1() {
        when(notificationMapper.selectList(any())).thenReturn(rows(2));

        CursorPage<Notification> zero = notificationService.list(UID, null, null, null, 0);
        assertEquals(1, zero.list().size());
        assertTrue(zero.hasMore());

        CursorPage<Notification> negative = notificationService.list(UID, null, null, null, -5);
        assertEquals(1, negative.list().size());
        assertTrue(negative.hasMore());
    }

    @Test
    @DisplayName("NL-06 size=999 → 夹取为 50，返回 51 行时截断为 50 条")
    void nl06SizeClampedToMax50() {
        when(notificationMapper.selectList(any())).thenReturn(rows(51));

        CursorPage<Notification> page = notificationService.list(UID, null, null, null, 999);

        assertEquals(50, page.list().size());
        assertTrue(page.hasMore());
        assertEquals("51", page.nextCursor());
    }

    @Test
    @DisplayName("NL-07 三参重载 → 委托给 type=null、unreadOnly=false 的五参版本")
    void nl07ThreeArgOverloadDelegates() {
        when(notificationMapper.selectList(any())).thenReturn(rows(1));

        CursorPage<Notification> page = notificationService.list(UID, 30L, 20);

        assertEquals(1, page.list().size());
        assertNull(page.nextCursor());
        verify(notificationMapper).selectList(any());
    }

    // ============================================== unreadCount / unreadSummary

    @Test
    @DisplayName("UC-01 count 为 null → 归零，不抛 NPE")
    void uc01NullCountBecomesZero() {
        when(notificationMapper.selectCount(any())).thenReturn(null);

        assertEquals(0L, notificationService.unreadCount(UID));
    }

    @Test
    @DisplayName("UC-02 count 非零 → 原样返回")
    void uc02RealCount() {
        when(notificationMapper.selectCount(any())).thenReturn(7L);

        assertEquals(7L, notificationService.unreadCount(UID));
    }

    @Test
    @DisplayName("US-01 四类混合（含 null）→ 分类键小写、total 累加、total/count 双键同值")
    void us01SummaryMixedCounts() {
        // NotifType.values() = TASK, FUND, FORUM, SYSTEM
        when(notificationMapper.selectCount(any())).thenReturn(2L, null, 3L, 0L);

        Map<String, Long> summary = notificationService.unreadSummary(UID);

        assertEquals(2L, summary.get("task"));
        assertEquals(0L, summary.get("fund"), "selectCount 返回 null 必须归零");
        assertEquals(3L, summary.get("forum"));
        assertEquals(0L, summary.get("system"));
        assertEquals(5L, summary.get("total"));
        assertEquals(5L, summary.get("count"), "红点历史上两个键名都用过，必须同时给");
        assertEquals(5L, summary.get("total") + 0L);
        assertEquals(6, summary.size(), "4 个分类键 + total + count");
    }

    @Test
    @DisplayName("US-02 全部为 0 → total/count 都是 0，键仍齐全")
    void us02SummaryAllZero() {
        when(notificationMapper.selectCount(any())).thenReturn(0L);

        Map<String, Long> summary = notificationService.unreadSummary(UID);

        assertEquals(0L, summary.get("total"));
        assertEquals(0L, summary.get("count"));
        assertEquals(6, summary.size());
        assertTrue(summary.containsKey("task") && summary.containsKey("fund")
                && summary.containsKey("forum") && summary.containsKey("system"));
    }

    // ==================================================== markRead / markAllRead

    @Test
    @DisplayName("MR-01 markRead 参数顺序必须是 (id, userId)，写反会静默更新 0 行")
    void mr01MarkReadArgumentOrder() {
        notificationService.markRead(UID, 456L);

        verify(notificationMapper).markRead(456L, UID);
    }

    @Test
    @DisplayName("MR-02 markAllRead 按用户批量已读")
    void mr02MarkAllRead() {
        notificationService.markAllRead(UID);

        verify(notificationMapper).markAllRead(UID);
    }
}
