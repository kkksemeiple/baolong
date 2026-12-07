package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import com.baolong.wsw.entity.BargainRecord;
import com.baolong.wsw.entity.Post;
import com.baolong.wsw.entity.Report;
import com.baolong.wsw.entity.Task;
import com.baolong.wsw.enums.BargainStatus;
import com.baolong.wsw.enums.TaskStatus;
import com.baolong.wsw.mapper.AuditItemMapper;
import com.baolong.wsw.mapper.BargainRecordMapper;
import com.baolong.wsw.mapper.PostMapper;
import com.baolong.wsw.mapper.ReportMapper;
import com.baolong.wsw.mapper.TaskMapper;
import com.baolong.wsw.mapper.UserCreditMapper;
import com.baolong.wsw.mapper.UserMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：分支 / 条件覆盖 —— InteractionService（议价 offer/respond + 举报 reportTask/reportPost）。
 *
 * <p>重点覆盖的判定：
 * <ul>
 *   <li>{@code offer}：{@code publisher==from}、{@code !WAITING}、{@code amount < 1 || amount > ceil}</li>
 *   <li>{@code respond}：{@code !publisher}、{@code !WAITING}、{@code record==null || !taskId.equals}、
 *       {@code !PENDING}、{@code accept} 三元、{@code updateReward==0}、{@code delta > 0 / delta < 0 / delta == 0}</li>
 *   <li>{@code reportTask}：{@code targetRole} 三元、{@code CLAIMANT} 分支（{@code claimantId==null}、
 *       {@code claimant==reporter}）、{@code PUBLISHER} 分支（{@code publisher==reporter}）</li>
 *   <li>{@code reportPost}：{@code post==null}、{@code author==reporter}</li>
 *   <li>{@code submitReport}：类型白名单、理由/证据长度、重复举报、唯一索引兜底</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-分支覆盖：InteractionService 议价与举报")
class InteractionServiceBranchTest {

    private static final Long TASK_ID = 100L;
    private static final Long PUBLISHER = 1L;
    private static final Long TAKER = 2L;
    private static final Long POST_ID = 200L;

    @Mock
    private TaskMapper taskMapper;
    @Mock
    private PostMapper postMapper;
    @Mock
    private BargainRecordMapper bargainRecordMapper;
    @Mock
    private ReportMapper reportMapper;
    @Mock
    private AuditItemMapper auditItemMapper;
    @Mock
    private UserMapper userMapper;
    @Mock
    private UserCreditMapper userCreditMapper;
    @Mock
    private NotificationService notificationService;
    @Mock
    private WalletService walletService;

    @InjectMocks
    private InteractionService interactionService;

    private Task task(String status, long reward) {
        Task t = new Task();
        t.setId(TASK_ID);
        t.setTitle("任务");
        t.setStatus(status);
        t.setReward(reward);
        t.setPublisherId(PUBLISHER);
        return t;
    }

    private BargainRecord bargain(Long fromUser, Long amount, String status) {
        BargainRecord r = new BargainRecord();
        r.setId(10L);
        r.setTaskId(TASK_ID);
        r.setFromUserId(fromUser);
        r.setToUserId(PUBLISHER);
        r.setAmount(amount);
        r.setStatus(status);
        return r;
    }

    // ------------------------------------------------------------------ offer

    @Test
    @DisplayName("IO-01 条件 publisher==from：自己给自己报价，拒绝")
    void offerRejectsSelfBargain() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        assertThrows(BizException.class, () -> interactionService.offer(TASK_ID, PUBLISHER, 50L, "便宜点"));
    }

    @Test
    @DisplayName("IO-02 条件 !WAITING：任务不在待接单状态，拒绝")
    void offerRejectsNonWaitingTask() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.IN_PROGRESS.name(), 100L));

        assertThrows(BizException.class, () -> interactionService.offer(TASK_ID, TAKER, 50L, "便宜点"));
    }

    @Test
    @DisplayName("IO-03 条件 amount < 1：报 0 元，拒绝（下限守卫）")
    void offerRejectsZeroAmount() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        assertThrows(BizException.class, () -> interactionService.offer(TASK_ID, TAKER, 0L, "免费"));
    }

    @Test
    @DisplayName("IO-04 条件 amount > ceil：超过报酬 1.5 倍，拒绝")
    void offerRejectsOverCeilAmount() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        assertThrows(BizException.class, () -> interactionService.offer(TASK_ID, TAKER, 151L, "狮子大开口"));
    }

    @Test
    @DisplayName("IO-05 正常报价：失效本人上一条 + 插入 PENDING + 通知发布人")
    void offerSucceeds() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        interactionService.offer(TASK_ID, TAKER, 80L, "80 接");

        verify(bargainRecordMapper).invalidatePendingByUser(TASK_ID, TAKER);
        ArgumentCaptor<BargainRecord> captor = ArgumentCaptor.forClass(BargainRecord.class);
        verify(bargainRecordMapper).insert(captor.capture());
        assertEquals(BargainStatus.PENDING.name(), captor.getValue().getStatus());
        assertEquals(80L, captor.getValue().getAmount());
        verify(notificationService).pushTask(eq(PUBLISHER), any(), any(), eq(TASK_ID));
    }

    // ------------------------------------------------------------------ respond

    @Test
    @DisplayName("IR-01 条件 !publisher：非发布人处理报价，拒绝")
    void respondRejectsNonPublisher() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        assertThrows(BizException.class, () -> interactionService.respond(TASK_ID, TAKER, 10L, true, ""));
    }

    @Test
    @DisplayName("IR-02 条件 !WAITING：任务已不在待接单，拒绝")
    void respondRejectsNonWaitingTask() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.IN_PROGRESS.name(), 100L));

        assertThrows(BizException.class, () -> interactionService.respond(TASK_ID, PUBLISHER, 10L, true, ""));
    }

    @Test
    @DisplayName("IR-03 条件 record==null：报价不存在，拒绝")
    void respondRejectsMissingBargain() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(bargainRecordMapper.selectById(10L)).thenReturn(null);

        assertThrows(BizException.class, () -> interactionService.respond(TASK_ID, PUBLISHER, 10L, true, ""));
    }

    @Test
    @DisplayName("IR-04 条件 record.taskId != taskId：跨任务报价，拒绝")
    void respondRejectsBargainOfOtherTask() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        BargainRecord r = bargain(TAKER, 80L, BargainStatus.PENDING.name());
        r.setTaskId(999L);
        when(bargainRecordMapper.selectById(10L)).thenReturn(r);

        assertThrows(BizException.class, () -> interactionService.respond(TASK_ID, PUBLISHER, 10L, true, ""));
    }

    @Test
    @DisplayName("IR-05 条件 status!=PENDING：报价已处理，拒绝")
    void respondRejectsNonPendingBargain() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(bargainRecordMapper.selectById(10L)).thenReturn(bargain(TAKER, 80L, BargainStatus.ACCEPTED.name()));

        assertThrows(BizException.class, () -> interactionService.respond(TASK_ID, PUBLISHER, 10L, true, ""));
    }

    @Test
    @DisplayName("IR-06 accept=true 且 delta>0：成交价高于原报酬，补冻差额")
    void respondAcceptWithHigherPriceFreezesDelta() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(bargainRecordMapper.selectById(10L)).thenReturn(bargain(TAKER, 120L, BargainStatus.PENDING.name()));
        when(taskMapper.updateReward(TASK_ID, PUBLISHER, 120L)).thenReturn(1);

        interactionService.respond(TASK_ID, PUBLISHER, 10L, true, "");

        verify(walletService).freeze(eq(PUBLISHER), eq(20L), any(), eq(TASK_ID), any(), any(), any());
        verify(bargainRecordMapper).invalidatePending(TASK_ID);
    }

    @Test
    @DisplayName("IR-07 accept=true 且 delta<0：成交价低于原报酬，退回差额")
    void respondAcceptWithLowerPriceUnfreezesDelta() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(bargainRecordMapper.selectById(10L)).thenReturn(bargain(TAKER, 60L, BargainStatus.PENDING.name()));
        when(taskMapper.updateReward(TASK_ID, PUBLISHER, 60L)).thenReturn(1);

        interactionService.respond(TASK_ID, PUBLISHER, 10L, true, "");

        verify(walletService).unfreeze(eq(PUBLISHER), eq(40L), any(), eq(TASK_ID), any(), any(), any());
    }

    @Test
    @DisplayName("IR-08 accept=true 且 delta==0：成交价等于原报酬，不动资金")
    void respondAcceptWithSamePriceSkipsWallet() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(bargainRecordMapper.selectById(10L)).thenReturn(bargain(TAKER, 100L, BargainStatus.PENDING.name()));
        when(taskMapper.updateReward(TASK_ID, PUBLISHER, 100L)).thenReturn(1);

        interactionService.respond(TASK_ID, PUBLISHER, 10L, true, "");

        verify(walletService, never()).freeze(anyLong(), anyLong(), any(), any(), any(), any(), any());
        verify(walletService, never()).unfreeze(anyLong(), anyLong(), any(), any(), any(), any(), any());
        verify(bargainRecordMapper).invalidatePending(TASK_ID);
    }

    @Test
    @DisplayName("IR-09 accept=true 且 updateReward==0：状态已变，拒绝")
    void respondAcceptFailsWhenRewardNotUpdated() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(bargainRecordMapper.selectById(10L)).thenReturn(bargain(TAKER, 120L, BargainStatus.PENDING.name()));
        when(taskMapper.updateReward(TASK_ID, PUBLISHER, 120L)).thenReturn(0);

        assertThrows(BizException.class, () -> interactionService.respond(TASK_ID, PUBLISHER, 10L, true, ""));
    }

    @Test
    @DisplayName("IR-10 accept=false：拒绝报价，不发资金操作")
    void respondRejectSendsNotificationOnly() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(bargainRecordMapper.selectById(10L)).thenReturn(bargain(TAKER, 80L, BargainStatus.PENDING.name()));

        interactionService.respond(TASK_ID, PUBLISHER, 10L, false, "太贵");

        verify(walletService, never()).freeze(anyLong(), anyLong(), any(), any(), any(), any(), any());
        verify(walletService, never()).unfreeze(anyLong(), anyLong(), any(), any(), any(), any(), any());
        verify(notificationService).pushTask(eq(TAKER), any(), any(), eq(TASK_ID));
    }

    // ------------------------------------------------------------------ list

    @Test
    @DisplayName("IL-01 非任务相关方查看报价：forbidden")
    void listRejectsUnrelatedUser() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        assertThrows(BizException.class, () -> interactionService.list(TASK_ID, 999L));
    }

    @Test
    @DisplayName("IL-02 相关方但无报价：返回空列表")
    void listReturnsEmpty() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(bargainRecordMapper.selectList(any())).thenReturn(java.util.List.of());

        var result = interactionService.list(TASK_ID, PUBLISHER);

        assertTrue(result.isEmpty());
    }

    // ------------------------------------------------------------------ reportTask

    @Test
    @DisplayName("IT-01 举报接单人但任务无接单人：claimantId==null，拒绝")
    void reportTaskRejectsWhenNoClaimant() {
        Task t = task(TaskStatus.IN_PROGRESS.name(), 100L);
        t.setClaimantId(null);
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);

        assertThrows(BizException.class, () ->
                interactionService.reportTask(TASK_ID, PUBLISHER, "NO_SHOW", "CLAIMANT", "爽约", null));
    }

    @Test
    @DisplayName("IT-02 举报接单人却是自己：claimant==reporter，拒绝")
    void reportTaskRejectsSelfAsClaimant() {
        Task t = task(TaskStatus.IN_PROGRESS.name(), 100L);
        t.setClaimantId(TAKER);
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);

        assertThrows(BizException.class, () ->
                interactionService.reportTask(TASK_ID, TAKER, "NO_SHOW", "CLAIMANT", "爽约", null));
    }

    @Test
    @DisplayName("IT-03 举报接单人正常：提交举报")
    void reportTaskClaimantSucceeds() {
        Task t = task(TaskStatus.IN_PROGRESS.name(), 100L);
        t.setClaimantId(TAKER);
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);
        when(reportMapper.selectCount(any())).thenReturn(0L);

        interactionService.reportTask(TASK_ID, PUBLISHER, "NO_SHOW", "CLAIMANT", "爽约", null);

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportMapper).insert(captor.capture());
        assertEquals("CLAIMANT", captor.getValue().getTargetRole());
        assertEquals(PUBLISHER, captor.getValue().getReporterId());
    }

    @Test
    @DisplayName("IT-04 举报发布人却是自己：publisher==reporter，拒绝")
    void reportTaskRejectsSelfAsPublisher() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        assertThrows(BizException.class, () ->
                interactionService.reportTask(TASK_ID, PUBLISHER, "ILLEGAL_CONTENT", null, "违规", null));
    }

    @Test
    @DisplayName("IT-05 targetRole 空 → 归 PUBLISHER，正常举报发布人")
    void reportTaskPublisherSucceeds() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(reportMapper.selectCount(any())).thenReturn(0L);

        interactionService.reportTask(TASK_ID, TAKER, "ILLEGAL_CONTENT", "  ", "违规", null);

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportMapper).insert(captor.capture());
        assertEquals("PUBLISHER", captor.getValue().getTargetRole());
    }

    // ------------------------------------------------------------------ reportPost

    @Test
    @DisplayName("IP-01 帖子不存在：post==null，拒绝")
    void reportPostRejectsMissingPost() {
        when(postMapper.selectById(POST_ID)).thenReturn(null);

        assertThrows(BizException.class, () ->
                interactionService.reportPost(POST_ID, TAKER, "ILLEGAL_CONTENT", "违规", null));
    }

    @Test
    @DisplayName("IP-02 举报自己的帖子：author==reporter，拒绝")
    void reportPostRejectsSelfPost() {
        Post p = new Post();
        p.setId(POST_ID);
        p.setAuthorId(TAKER);
        when(postMapper.selectById(POST_ID)).thenReturn(p);

        assertThrows(BizException.class, () ->
                interactionService.reportPost(POST_ID, TAKER, "ILLEGAL_CONTENT", "违规", null));
    }

    @Test
    @DisplayName("IP-03 正常举报帖子：提交举报")
    void reportPostSucceeds() {
        Post p = new Post();
        p.setId(POST_ID);
        p.setTitle("帖子");
        p.setAuthorId(PUBLISHER);
        when(postMapper.selectById(POST_ID)).thenReturn(p);
        when(reportMapper.selectCount(any())).thenReturn(0L);

        interactionService.reportPost(POST_ID, TAKER, "ILLEGAL_CONTENT", "违规", null);

        verify(reportMapper).insert(any(Report.class));
    }

    // ------------------------------------------------------------------ submitReport（经 reportTask/reportPost 触发）

    @Test
    @DisplayName("IS-01 非法 type：归 OTHER")
    void submitReportFallsBackToOtherType() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(reportMapper.selectCount(any())).thenReturn(0L);

        interactionService.reportTask(TASK_ID, TAKER, "不存在的类型", null, "违规", null);

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportMapper).insert(captor.capture());
        assertEquals("OTHER", captor.getValue().getType());
    }

    @Test
    @DisplayName("IS-02 理由为空：reason 空串，拒绝")
    void submitReportRejectsEmptyReason() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        assertThrows(BizException.class, () ->
                interactionService.reportTask(TASK_ID, TAKER, "OTHER", null, "  ", null));
    }

    @Test
    @DisplayName("IS-03 理由超 400 字：拒绝")
    void submitReportRejectsOverlongReason() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        assertThrows(BizException.class, () ->
                interactionService.reportTask(TASK_ID, TAKER, "OTHER", null, "长".repeat(401), null));
    }

    @Test
    @DisplayName("IS-04 证据超 900 字：拒绝")
    void submitReportRejectsOverlongEvidence() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));

        assertThrows(BizException.class, () ->
                interactionService.reportTask(TASK_ID, TAKER, "OTHER", null, "违规", "证".repeat(901)));
    }

    @Test
    @DisplayName("IS-05 重复举报：duplicated>0，拒绝")
    void submitReportRejectsDuplicate() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(reportMapper.selectCount(any())).thenReturn(1L);

        assertThrows(BizException.class, () ->
                interactionService.reportTask(TASK_ID, TAKER, "OTHER", null, "违规", null));
    }

    @Test
    @DisplayName("IS-06 并发重复举报：DuplicateKeyException 兜底")
    void submitReportRejectsDuplicateOnInsert() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name(), 100L));
        when(reportMapper.selectCount(any())).thenReturn(0L);
        doThrow(new DuplicateKeyException("dup")).when(reportMapper).insert(any(Report.class));

        assertThrows(BizException.class, () ->
                interactionService.reportTask(TASK_ID, TAKER, "OTHER", null, "违规", null));
    }
}
