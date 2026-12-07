package com.baolong.wsw.service;

import com.baolong.wsw.entity.AuditItem;
import com.baolong.wsw.mapper.AuditItemMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

/**
 * 白盒测试：分支 / 条件覆盖 —— AuditService.enqueue 审核入队。
 *
 * <p>控制流：{@code enqueue} 只有一个 try/catch 结构，真正的判定集中在
 * {@code truncate} 的三元表达式 {@code text.length() <= max ? text : substring}，
 * 以及入参为 null 时的三元兜底（置空串）。
 *
 * <pre>
 *   ① title == null ?  ──T──▶ ""（条件①T）
 *        │F
 *   ② title.length() <= 120 ? ──T──▶ 原样（条件②T）
 *        │F ──▶ 截断到 120（条件②F）
 *   （content / hitReason 同理，上限 2000 / 200）
 *   ③ insert 抛异常 ? ──T──▶ 吞掉，仅打日志（catch 分支）
 *        │F ──▶ 正常结束
 * </pre>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-分支覆盖：AuditService 审核入队")
class AuditServiceBranchTest {

    @Mock
    private AuditItemMapper auditItemMapper;

    @InjectMocks
    private AuditService auditService;

    private AuditItem captured() {
        ArgumentCaptor<AuditItem> captor = ArgumentCaptor.forClass(AuditItem.class);
        verify(auditItemMapper).insert(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("AU-01 正常入队：三个字段均非空且不超长，截断分支取 false")
    void enqueueInsertsItemWithoutTruncation() {
        auditService.enqueue("POST", 1L, "标题", "内容", 2L, "敏感词：代考");

        AuditItem item = captured();
        assertEquals("POST", item.getTargetType());
        assertEquals(1L, item.getTargetId());
        assertEquals("标题", item.getTitle());
        assertEquals("内容", item.getContent());
        assertEquals("敏感词：代考", item.getHitReason());
        assertEquals("PENDING", item.getStatus());
        assertEquals(2L, item.getAuthorId());
    }

    @Test
    @DisplayName("AU-02 null 入参：title/content/hitReason 三元取 true，落库为空串")
    void enqueueTreatsNullAsEmptyString() {
        auditService.enqueue("TASK", 9L, null, null, null, null);

        AuditItem item = captured();
        assertEquals("", item.getTitle());
        assertEquals("", item.getContent());
        assertEquals("", item.getHitReason());
    }

    @Test
    @DisplayName("AU-03 超长字段：截断分支取 true，分别截到 120/2000/200")
    void enqueueTruncatesOversizeFields() {
        auditService.enqueue("POST", 1L,
                "a".repeat(200), "b".repeat(3000), 2L, "c".repeat(300));

        AuditItem item = captured();
        assertEquals(120, item.getTitle().length());
        assertEquals(2000, item.getContent().length());
        assertEquals(200, item.getHitReason().length());
    }

    @Test
    @DisplayName("AU-04 入队抛异常：catch 分支吞掉，不向上抛出")
    void enqueueSwallowsInsertFailure() {
        doThrow(new RuntimeException("db down")).when(auditItemMapper).insert(any(AuditItem.class));

        assertDoesNotThrow(() ->
                auditService.enqueue("POST", 1L, "标题", "内容", 2L, "敏感词"));

        verify(auditItemMapper).insert(any(AuditItem.class));
    }
}
