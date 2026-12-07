package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import com.baolong.wsw.dto.TaskDto;
import com.baolong.wsw.entity.Favorite;
import com.baolong.wsw.entity.Task;
import com.baolong.wsw.entity.TaskClaim;
import com.baolong.wsw.entity.User;
import com.baolong.wsw.enums.TaskStatus;
import com.baolong.wsw.mapper.AdminOpLogMapper;
import com.baolong.wsw.mapper.BrowseHistoryMapper;
import com.baolong.wsw.mapper.DisputeMapper;
import com.baolong.wsw.mapper.FavoriteMapper;
import com.baolong.wsw.mapper.TaskClaimMapper;
import com.baolong.wsw.mapper.TaskMapper;
import com.baolong.wsw.mapper.UserCreditMapper;
import com.baolong.wsw.mapper.UserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）——李浩铭模块「接单履约 8 端点」。
 *
 * <p>分工书 4.3 把 {@code POST /tasks/{id}/claim|submit|confirm|reject|abandon|dispute}
 * 与 {@code favorite/unfavorite} 划给李浩铭；这些方法落在 {@link TaskService}
 * （张艺博主写的共用文件），上两轮的基本路径测试完全没有触及，本类补齐。
 *
 * <h3>一、claim 控制流图与圈复杂度</h3>
 * <pre>
 *  require(taskId)
 *   ① publisherId == userId ? ─▶ SELF_ACCEPT(40001)
 *   ② status != WAITING ?      ─▶ TASK_ALREADY_TAKEN(40902)
 *   ③ deadline &lt; now ?        ─▶ DEADLINE_EXPIRED(40906)
 *   ④ !canAccept ?             ─▶ CREDIT_LIMIT(40301)
 *   ⑤ claimant == null || !APPROVED ? ─▶ 40002（未实名）
 *   [requireNotDebtOverdue]    ─▶ 逾期由 WalletService 抛异常
 *   ⑥ conflict.blocked() ?     ─▶ CONFLICT_SCHEDULE(40903)
 *   ⑦ taskMapper.claim(...) == 0 ? ─▶ explainClaimFailure
 *        ⑧ latest == null ? 40401 ／ ⑨ deadline 过期 ? 40906
 *        ⑩ status != WAITING ? 40902 ／ 否则 40904
 *   ⑪ claimMapper.selectOne == null ? ─T─▶ insert 新记录
 *        │F                              │
 *        ▼                              │
 *   archiveAbandonedClaim(⑫ claim==null||!CANCELLED, ⑬ try/catch)
 *   ⑭ reopenForClaim(...) == 0 ? ─▶ 40901
 *        │F
 *   pushTask → ensureForTask → toVO ─▶ END
 * </pre>
 * <p>判定节点 13 个，<b>V(G) = 14</b>；路径集 CL-01~CL-14。
 * <b>不可行路径剔除</b>：{@code reopenForClaim == 0} 只在 {@code existing != null} 分支内出现，
 * 「existing=null 且 reopen=0」不可行；归档的 try/catch 失败分支只记 warn、不影响主流程，
 * 单列 CL-15 作异常路径补充。
 *
 * <h3>二、其余方法的路径集</h3>
 * <pre>
 *  submit        V(G)=6   SB-01 非接单方 / SB-02 需凭证却没传 / SB-03 需凭证且已传 /
 *                          SB-04 taskMapper.submit=0 / SB-05 claimMapper.submit=0 / SB-06 全成功
 *  confirm       V(G)=8   CF-01 非发布人 / CF-02 rating&lt;1 / CF-03 rating&gt;5 /
 *                          CF-04 req=null|rating=null / CF-05 confirm=0 / CF-06 settle=0 /
 *                          CF-07 held != reward / CF-08 claimant=null / CF-09 全成功
 *  reject        V(G)=5   RJ-01 非发布人 / RJ-02 reject=0 / RJ-03 claimant=null /
 *                          RJ-04 req=null 用默认文案 / RJ-05 自定义文案 / RJ-06 全成功
 *  abandon       V(G)=7   AB-01 非接单方 / AB-02 reopen=0 / AB-03 reward=null /
 *                          AB-04 version=null / AB-05 publisherShare&gt;0 /
 *                          AB-06 publisherShare=0 / AB-07 百分比与天数夹取 / AB-08 全成功
 *  raiseDispute  V(G)=5   DS-01 非相关方 / DS-02 raiseDispute=0 / DS-03 已有 PENDING /
 *                          DS-04 other=null / DS-05 全成功
 *  favorite      V(G)=3   FV-01 已收藏 / FV-02 未收藏 / FV-03 欠款逾期被拒
 *  unfavorite    V(G)=2   UF-01 deleted&gt;0 / UF-02 deleted=0
 * </pre>
 *
 * <p><b>说明</b>：只新增测试，不改生产代码；断言聚焦错误码、影响行数判定、
 * 「写库前必须判 rows」、幂等/去重、通知与自动建会话的调用顺序。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-基本路径：TaskService 接单履约 8 端点（李浩铭）")
class TaskServiceFulfillmentBasisPathTest {

    private static final Long TASK_ID = 100L;
    private static final Long PUB = 1L;     // 发布人
    private static final Long TAKER = 2L;   // 接单方
    private static final Long UID = TAKER; // 多数用例以接单方视角调用

    @Mock private TaskMapper taskMapper;
    @Mock private TaskClaimMapper claimMapper;
    @Mock private FavoriteMapper favoriteMapper;
    @Mock private BrowseHistoryMapper browseHistoryMapper;
    @Mock private UserMapper userMapper;
    @Mock private UserCreditMapper userCreditMapper;
    @Mock private WalletService walletService;
    @Mock private CreditService creditService;
    @Mock private NotificationService notificationService;
    @Mock private ConfigService configService;
    @Mock private ObjectMapper objectMapper;
    @Mock private AuditService auditService;
    @Mock private DisputeMapper disputeMapper;
    @Mock private MessageService messageService;
    @Mock private AdminOpLogMapper adminOpLogMapper;

    @InjectMocks private TaskService taskService;

    // ------------------------------------------------------------------ 夹具

    private Task task() {
        Task t = new Task();
        t.setId(TASK_ID);
        t.setTitle("帮取快递");
        t.setType("OTHER");           // OTHER.needProof() = false，便于走通「无需凭证」分支
        t.setStatus(TaskStatus.WAITING.name());
        t.setReward(100L);
        t.setPublisherId(PUB);
        t.setClaimantId(null);
        t.setDeadline(LocalDateTime.now().plusDays(1));
        t.setVersion(3);
        return t;
    }

    private Task claimedTask(String status) {
        Task t = task();
        t.setStatus(status);
        t.setClaimantId(TAKER);
        return t;
    }

    private User approvedUser() {
        User u = new User();
        u.setId(UID);
        u.setAuthStatus("APPROVED");
        return u;
    }

    /** 成功路径末尾 toVO → toVOs 需要四个批量查询返回空集合 */
    private void stubVoWiring() {
        when(userMapper.selectBatchIds(any())).thenReturn(List.of());
        when(userCreditMapper.selectBatchIds(any())).thenReturn(List.of());
        when(favoriteMapper.selectList(any())).thenReturn(List.of());
        when(claimMapper.selectList(any())).thenReturn(List.of());
    }

    /** claim 走完前 6 道守卫所需的前置桩，casRows 控制 CAS 是否成功 */
    private void stubClaimPreconditions(int casRows) {
        when(creditService.canAccept(UID)).thenReturn(true);
        when(userMapper.selectById(UID)).thenReturn(approvedUser());
        when(taskMapper.selectList(any())).thenReturn(List.of()); // checkConflict 无在途任务
        when(taskMapper.claim(eq(TASK_ID), eq(UID), any())).thenReturn(casRows);
    }

    private TaskClaim cancelledClaim() {
        TaskClaim c = new TaskClaim();
        c.setTaskId(TASK_ID);
        c.setClaimerId(9L);
        c.setStatus("CANCELLED");
        c.setCancelBy("CLAIMER");
        c.setCancelReason("不想做了");
        return c;
    }

    // ============================================================== claim V(G)=14

    @Test
    @DisplayName("CL-01 ①T：不能接自己发布的任务 → 40001")
    void cl01SelfAccept() {
        Task t = task();
        t.setPublisherId(UID);
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);

        assertEquals(40001, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
        verify(taskMapper, never()).claim(any(), any(), any());
    }

    @Test
    @DisplayName("CL-02 ②T：状态不是 WAITING → 40902")
    void cl02StatusNotWaiting() {
        Task t = claimedTask("IN_PROGRESS");
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);

        assertEquals(40902, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-03 ③T：已过截止时间 → 40906")
    void cl03DeadlineExpired() {
        Task t = task();
        t.setDeadline(LocalDateTime.now().minusHours(1));
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);

        assertEquals(40906, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-04 ④T：信誉不足 → 40301")
    void cl04CreditLimit() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(creditService.canAccept(UID)).thenReturn(false);

        assertEquals(40301, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-05 ⑤左T：用户不存在 → 40002（接单前必须实名）")
    void cl05ClaimantNotFound() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(creditService.canAccept(UID)).thenReturn(true);
        when(userMapper.selectById(UID)).thenReturn(null);

        assertEquals(40002, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-06 ⑤右T：未实名认证 → 40002")
    void cl06NotRealNameApproved() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(creditService.canAccept(UID)).thenReturn(true);
        User u = approvedUser();
        u.setAuthStatus("NONE");
        when(userMapper.selectById(UID)).thenReturn(u);

        assertEquals(40002, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-07 ⑥T：与在途任务时间冲突 → 40903")
    void cl07ScheduleConflict() {
        when(creditService.canAccept(UID)).thenReturn(true);
        when(userMapper.selectById(UID)).thenReturn(approvedUser());
        Task occupied = claimedTask("IN_PROGRESS");
        occupied.setStartTime(LocalDateTime.now().plusHours(1));
        occupied.setDurationMinutes(60);
        occupied.setLocation("1 号楼");
        Task t = task();
        t.setType("PICKUP"); // EXCLUSIVE
        t.setStartTime(LocalDateTime.now().plusHours(1));
        t.setDurationMinutes(60);
        t.setLocation("1 号楼");
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);
        when(taskMapper.selectList(any())).thenReturn(List.of(occupied));

        assertEquals(40903, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-08 ⑦T⑧T：CAS 失败且重读任务已不存在 → 40401")
    void cl08CasFailTaskDeleted() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task()).thenReturn(null);
        stubClaimPreconditions(0);

        assertEquals(40401, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-09 ⑦T⑨T：CAS 失败且重读发现已过期 → 40906")
    void cl09CasFailDeadlineExpired() {
        Task latest = task();
        latest.setDeadline(LocalDateTime.now().minusMinutes(1));
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(), latest);
        stubClaimPreconditions(0);

        assertEquals(40906, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-10 ⑦T⑩T：CAS 失败且重读状态已变 → 40902")
    void cl10CasFailAlreadyTaken() {
        Task latest = claimedTask("IN_PROGRESS");
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(), latest);
        stubClaimPreconditions(0);

        assertEquals(40902, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-11 ⑦T：CAS 失败但任务仍可抢 → 40904 版本冲突")
    void cl11CasFailVersionConflict() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(), task());
        stubClaimPreconditions(0);

        assertEquals(40904, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 3)).getCode());
    }

    @Test
    @DisplayName("CL-12 ⑪T：首次接单 → insert 新记录 + 通知发布人 + 自动建会话")
    void cl12FirstClaimCreatesRecordAndConversation() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        stubClaimPreconditions(1);
        when(claimMapper.selectOne(any())).thenReturn(null);
        stubVoWiring();

        assertNotNull(taskService.claim(UID, TASK_ID, 3));

        ArgumentCaptor<TaskClaim> cap = ArgumentCaptor.forClass(TaskClaim.class);
        verify(claimMapper).insert(cap.capture());
        assertEquals(TASK_ID, cap.getValue().getTaskId());
        assertEquals(UID, cap.getValue().getClaimerId());
        assertEquals("IN_PROGRESS", cap.getValue().getStatus());
        verify(notificationService).pushTask(eq(PUB), any(), any(), eq(TASK_ID));
        verify(messageService).ensureForTask(TASK_ID);
        verify(claimMapper, never()).reopenForClaim(any(), any());
    }

    @Test
    @DisplayName("CL-13 ⑪F⑭F：放弃过的任务被重新接 → 先归档旧记录再复用同一行")
    void cl13ReopenReusesCancelledRow() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        stubClaimPreconditions(1);
        when(claimMapper.selectOne(any())).thenReturn(cancelledClaim());
        when(claimMapper.reopenForClaim(TASK_ID, UID)).thenReturn(1);
        stubVoWiring();

        assertNotNull(taskService.claim(UID, TASK_ID, 4));

        verify(adminOpLogMapper).insert(any(com.baolong.wsw.entity.AdminOpLog.class)); // 归档不可变审计流水
        verify(claimMapper, never()).insert(any(TaskClaim.class));
        verify(messageService).ensureForTask(TASK_ID);
    }

    @Test
    @DisplayName("CL-14 ⑪F⑭T：旧记录状态异常、reopen 影响 0 行 → 40901，不继续建会话")
    void cl14ReopenFailedRollsBack() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        stubClaimPreconditions(1);
        when(claimMapper.selectOne(any())).thenReturn(cancelledClaim());
        when(claimMapper.reopenForClaim(TASK_ID, UID)).thenReturn(0);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.claim(UID, TASK_ID, 4)).getCode());
        verify(messageService, never()).ensureForTask(any());
    }

    @Test
    @DisplayName("CL-15 异常补充：归档写日志失败只记 warn，不阻断接单主流程")
    void cl15ArchiveFailureDoesNotBlockClaim() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        stubClaimPreconditions(1);
        TaskClaim c = cancelledClaim();
        when(claimMapper.selectOne(any())).thenReturn(c);
        when(claimMapper.reopenForClaim(TASK_ID, UID)).thenReturn(1);
        when(adminOpLogMapper.insert(any(com.baolong.wsw.entity.AdminOpLog.class))).thenThrow(new RuntimeException("log down"));
        stubVoWiring();

        assertDoesNotThrow(() -> taskService.claim(UID, TASK_ID, 4));
        verify(messageService).ensureForTask(TASK_ID);
    }

    @Test
    @DisplayName("CL-16 条件补充：旧记录不是 CANCELLED → 不归档，但仍走复用流程")
    void cl16NonCancelledRowSkipsArchive() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        stubClaimPreconditions(1);
        TaskClaim c = cancelledClaim();
        c.setStatus("IN_PROGRESS");
        when(claimMapper.selectOne(any())).thenReturn(c);
        when(claimMapper.reopenForClaim(TASK_ID, UID)).thenReturn(1);
        stubVoWiring();

        assertNotNull(taskService.claim(UID, TASK_ID, 4));
        verify(adminOpLogMapper, never()).insert(any(com.baolong.wsw.entity.AdminOpLog.class));
    }

    // ============================================================== submit V(G)=6

    @Test
    @DisplayName("SB-01：非接单方提交 → 40300")
    void sb01NotClaimant() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));

        assertEquals(40300, assertThrows(BizException.class,
                () -> taskService.submit(PUB, TASK_ID, new TaskDto.SubmitReq("done", null))).getCode());
    }

    @Test
    @DisplayName("SB-02：需凭证类型（PICKUP）却没传图片 → 40002")
    void sb02ProofRequiredButMissing() {
        Task t = claimedTask("IN_PROGRESS");
        t.setType("PICKUP");
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);

        assertEquals(40002, assertThrows(BizException.class,
                () -> taskService.submit(UID, TASK_ID, new TaskDto.SubmitReq("done", List.of()))).getCode());
        verify(taskMapper, never()).submit(any(), any());
    }

    @Test
    @DisplayName("SB-03：需凭证且已上传 → 继续走状态变更，凭证序列化后写入接单记录")
    void sb03ProofProvided() {
        Task t = claimedTask("IN_PROGRESS");
        t.setType("PICKUP");
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);
        when(taskMapper.submit(TASK_ID, UID)).thenReturn(1);
        when(claimMapper.submit(eq(TASK_ID), eq("done"), any())).thenReturn(1);
        stubVoWiring();

        assertNotNull(taskService.submit(UID, TASK_ID, new TaskDto.SubmitReq("done", List.of("/f.png"))));
        verify(claimMapper).submit(eq(TASK_ID), eq("done"), any());
    }

    @Test
    @DisplayName("SB-04：taskMapper.submit 影响 0 行 → 40901，不再写接单记录")
    void sb04TaskUpdateZeroRows() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));
        when(taskMapper.submit(TASK_ID, UID)).thenReturn(0);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.submit(UID, TASK_ID, new TaskDto.SubmitReq("done", null))).getCode());
        verify(claimMapper, never()).submit(any(), any(), any());
    }

    @Test
    @DisplayName("SB-05：接单记录 submit 影响 0 行 → 40901（打回重做后旧凭证残留防护）")
    void sb05ClaimUpdateZeroRows() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));
        when(taskMapper.submit(TASK_ID, UID)).thenReturn(1);
        when(claimMapper.submit(eq(TASK_ID), any(), any())).thenReturn(0);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.submit(UID, TASK_ID, new TaskDto.SubmitReq("done", null))).getCode());
    }

    @Test
    @DisplayName("SB-06：全成功 → 通知发布人 + 返回任务 VO")
    void sb06SubmitSuccess() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));
        when(taskMapper.submit(TASK_ID, UID)).thenReturn(1);
        when(claimMapper.submit(eq(TASK_ID), any(), any())).thenReturn(1);
        stubVoWiring();

        assertNotNull(taskService.submit(UID, TASK_ID, new TaskDto.SubmitReq("done", null)));
        verify(notificationService).pushTask(eq(PUB), any(), any(), eq(TASK_ID));
    }

    // ============================================================= confirm V(G)=8

    @Test
    @DisplayName("CF-01：非发布人确认 → 40300")
    void cf01NotPublisher() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));

        assertEquals(40300, assertThrows(BizException.class,
                () -> taskService.confirm(UID, TASK_ID, new TaskDto.ConfirmReq(5, "好"))).getCode());
    }

    @Test
    @DisplayName("CF-02 / CF-03：评分 0 与 6 越界 → 40002（不能刷分）")
    void cf02RatingOutOfRange() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));

        assertEquals(40002, assertThrows(BizException.class,
                () -> taskService.confirm(PUB, TASK_ID, new TaskDto.ConfirmReq(0, "x"))).getCode());
        assertEquals(40002, assertThrows(BizException.class,
                () -> taskService.confirm(PUB, TASK_ID, new TaskDto.ConfirmReq(6, "x"))).getCode());
        verify(taskMapper, never()).confirm(any(), any());
    }

    @Test
    @DisplayName("CF-04 条件补充：req=null / rating=null 不校验，仍可结算")
    void cf04NullReqAndNullRating() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));
        when(taskMapper.confirm(TASK_ID, PUB)).thenReturn(1);
        when(taskMapper.settle(TASK_ID)).thenReturn(1);
        when(walletService.heldForTask(PUB, TASK_ID)).thenReturn(100L);
        stubVoWiring();

        assertNotNull(taskService.confirm(PUB, TASK_ID, null));
        assertNotNull(taskService.confirm(PUB, TASK_ID, new TaskDto.ConfirmReq(null, null)));
        verify(claimMapper, org.mockito.Mockito.times(2)).confirm(eq(TASK_ID), isNull(), isNull());
    }

    @Test
    @DisplayName("CF-05：taskMapper.confirm 影响 0 行 → 40901")
    void cf05ConfirmZeroRows() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));
        when(taskMapper.confirm(TASK_ID, PUB)).thenReturn(0);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.confirm(PUB, TASK_ID, null)).getCode());
        verify(taskMapper, never()).settle(any());
    }

    @Test
    @DisplayName("CF-06：settle 影响 0 行 → 40901（防止钱发了状态没推进）")
    void cf06SettleZeroRows() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));
        when(taskMapper.confirm(TASK_ID, PUB)).thenReturn(1);
        when(taskMapper.settle(TASK_ID)).thenReturn(0);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.confirm(PUB, TASK_ID, null)).getCode());
        verify(walletService, never()).consumeFrozen(any(), anyLong());
    }

    @Test
    @DisplayName("CF-07：冻结额与报酬不一致 → 40901 阻止结算")
    void cf07HeldNotEqualToReward() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));
        when(taskMapper.confirm(TASK_ID, PUB)).thenReturn(1);
        when(taskMapper.settle(TASK_ID)).thenReturn(1);
        when(walletService.heldForTask(PUB, TASK_ID)).thenReturn(90L);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.confirm(PUB, TASK_ID, null)).getCode());
        verify(walletService, never()).consumeFrozen(any(), anyLong());
    }

    @Test
    @DisplayName("CF-08：接单方为 null → 跳过到账与信誉刷新，发布人仍刷新")
    void cf08NoClaimant() {
        Task t = task();
        t.setStatus("TO_CONFIRM");
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);
        when(taskMapper.confirm(TASK_ID, PUB)).thenReturn(1);
        when(taskMapper.settle(TASK_ID)).thenReturn(1);
        when(walletService.heldForTask(PUB, TASK_ID)).thenReturn(100L);
        stubVoWiring();

        assertNotNull(taskService.confirm(PUB, TASK_ID, null));
        verify(walletService, never()).income(eq(TAKER), anyLong(), any(), any(), any(), any(), any());
        verify(creditService).refresh(PUB);
        verify(creditService, never()).refresh(TAKER);
    }

    @Test
    @DisplayName("CF-09：全成功 → 释放冻结 + 接单方到账 + 双方信誉刷新")
    void cf09ConfirmSuccess() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));
        when(taskMapper.confirm(TASK_ID, PUB)).thenReturn(1);
        when(taskMapper.settle(TASK_ID)).thenReturn(1);
        when(walletService.heldForTask(PUB, TASK_ID)).thenReturn(100L);
        stubVoWiring();

        assertNotNull(taskService.confirm(PUB, TASK_ID, new TaskDto.ConfirmReq(5, "好评")));

        verify(walletService).consumeFrozen(PUB, 100L);
        verify(walletService).income(eq(TAKER), eq(100L), any(), eq(TASK_ID), any(), any(), eq(TASK_ID));
        verify(claimMapper).confirm(TASK_ID, 5, "好评");
        verify(creditService).refresh(TAKER);
        verify(creditService).refresh(PUB);
        verify(notificationService).pushFund(eq(TAKER), any(), any(), eq(TASK_ID));
    }

    // ============================================================== reject V(G)=5

    @Test
    @DisplayName("RJ-01：非发布人驳回 → 40300")
    void rj01NotPublisher() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));

        assertEquals(40300, assertThrows(BizException.class,
                () -> taskService.reject(UID, TASK_ID, null)).getCode());
    }

    @Test
    @DisplayName("RJ-02：reject 影响 0 行 → 40901")
    void rj02RejectZeroRows() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));
        when(taskMapper.reject(TASK_ID, PUB)).thenReturn(0);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.reject(PUB, TASK_ID, null)).getCode());
        verify(claimMapper, never()).reopenForRework(any());
    }

    @Test
    @DisplayName("RJ-03 / RJ-04：claimant 为 null 不通知；req 为 null 用默认文案")
    void rj03NoClaimantAndDefaultText() {
        Task t = task();
        t.setStatus("TO_CONFIRM");
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);
        when(taskMapper.reject(TASK_ID, PUB)).thenReturn(1);
        stubVoWiring();

        assertNotNull(taskService.reject(PUB, TASK_ID, null));
        verify(notificationService, never()).pushTask(any(), any(), any(), any());
        verify(claimMapper).reopenForRework(TASK_ID);
    }

    @Test
    @DisplayName("RJ-04c 条件补充：有接单方且 req 为 null → 走默认文案（补齐 L411 的 req!=null 假分支）")
    void rj04cClaimantPresentButReqNull() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));
        when(taskMapper.reject(TASK_ID, PUB)).thenReturn(1);
        stubVoWiring();

        assertNotNull(taskService.reject(PUB, TASK_ID, null));

        verify(notificationService).pushTask(eq(TAKER), any(),
                eq("发布人认为交付不合格，请修改后重新提交"), eq(TASK_ID));
    }

    @Test
    @DisplayName("RJ-05：自定义驳回理由透传给通知正文")
    void rj05CustomReason() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));
        when(taskMapper.reject(TASK_ID, PUB)).thenReturn(1);
        stubVoWiring();

        assertNotNull(taskService.reject(PUB, TASK_ID, new TaskDto.ConfirmReq(null, "照片不清晰")));

        verify(notificationService).pushTask(eq(TAKER), any(), eq("照片不清晰"), eq(TASK_ID));
    }

    // ============================================================= abandon V(G)=7

    @Test
    @DisplayName("AB-01：非接单方放弃 → 40300")
    void ab01NotClaimant() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));

        assertEquals(40300, assertThrows(BizException.class,
                () -> taskService.abandon(PUB, TASK_ID, "不做了")).getCode());
    }

    @Test
    @DisplayName("AB-02：reopen 影响 0 行 → 40901")
    void ab02ReopenZeroRows() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));
        when(taskMapper.reopen(TASK_ID, UID)).thenReturn(0);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.abandon(UID, TASK_ID, "不做了")).getCode());
        verify(walletService, never()).penalty(any(), anyLong(), any(), any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("AB-03 / AB-04：reward=null、version=null → 违约金兜底 1、幂等键不抛 NPE")
    void ab03NullRewardAndVersion() {
        Task t = claimedTask("IN_PROGRESS");
        t.setReward(null);
        t.setVersion(null);
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);
        when(taskMapper.reopen(TASK_ID, UID)).thenReturn(1);
        when(configService.getInt("abandonPenaltyPercent", 10)).thenReturn(10);
        when(configService.getInt("platformPenaltySharePercent", 50)).thenReturn(50);
        when(configService.getInt("debtRepayDays", 7)).thenReturn(7);
        stubVoWiring();

        assertNotNull(taskService.abandon(UID, TASK_ID, "不做了"));
        verify(walletService).penalty(eq(UID), eq(1L), any(), eq(TASK_ID), any(), any(), eq(TASK_ID * 1_000_000L));
    }

    @Test
    @DisplayName("AB-05：平台分成 50% → 违约金 10、发布人得 5，触发补偿入账")
    void ab05PublisherSharePositive() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));
        when(taskMapper.reopen(TASK_ID, UID)).thenReturn(1);
        when(configService.getInt("abandonPenaltyPercent", 10)).thenReturn(10);
        when(configService.getInt("platformPenaltySharePercent", 50)).thenReturn(50);
        when(configService.getInt("debtRepayDays", 7)).thenReturn(7);
        stubVoWiring();

        assertNotNull(taskService.abandon(UID, TASK_ID, "不做了"));

        long originId = TASK_ID * 1_000_000L + 3L;
        verify(walletService).penalty(eq(UID), eq(10L), any(), eq(TASK_ID), any(), any(), eq(originId));
        verify(walletService).income(eq(PUB), eq(5L), any(), eq(TASK_ID), any(), any(), eq(originId));
        verify(walletService).markDebtDue(UID, 7);
        verify(walletService, never()).unfreeze(any(), anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("AB-06：平台分成 100% → publisherShare=0，不给发布人打钱")
    void ab06PublisherShareZero() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));
        when(taskMapper.reopen(TASK_ID, UID)).thenReturn(1);
        when(configService.getInt("abandonPenaltyPercent", 10)).thenReturn(10);
        when(configService.getInt("platformPenaltySharePercent", 50)).thenReturn(100);
        when(configService.getInt("debtRepayDays", 7)).thenReturn(7);
        stubVoWiring();

        assertNotNull(taskService.abandon(UID, TASK_ID, "不做了"));
        verify(walletService, never()).income(any(), anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("AB-07 条件补充：百分比与补齐天数越界 → 夹取到合法区间")
    void ab07PercentAndDaysClamped() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));
        when(taskMapper.reopen(TASK_ID, UID)).thenReturn(1);
        when(configService.getInt("abandonPenaltyPercent", 10)).thenReturn(200);   // → 100
        when(configService.getInt("platformPenaltySharePercent", 50)).thenReturn(-5); // → 0
        when(configService.getInt("debtRepayDays", 7)).thenReturn(0);              // → 1
        stubVoWiring();

        assertNotNull(taskService.abandon(UID, TASK_ID, "不做了"));
        verify(walletService).penalty(eq(UID), eq(100L), any(), eq(TASK_ID), any(), any(), anyLong());
        verify(walletService).markDebtDue(UID, 1);
    }

    // ========================================================= raiseDispute V(G)=5

    @Test
    @DisplayName("DS-01：非任务相关方发起争议 → 40300")
    void ds01NotParty() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));

        assertEquals(40300, assertThrows(BizException.class,
                () -> taskService.raiseDispute(99L, TASK_ID, "有争议")).getCode());
    }

    @Test
    @DisplayName("DS-02：raiseDispute 影响 0 行 → 40901")
    void ds02ZeroRows() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));
        when(taskMapper.raiseDispute(TASK_ID, "有争议")).thenReturn(0);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.raiseDispute(UID, TASK_ID, "有争议")).getCode());
        verify(disputeMapper, never()).insert(any(com.baolong.wsw.entity.Dispute.class));
    }

    @Test
    @DisplayName("DS-03：已有 PENDING 争议 → 幂等，不重复建档")
    void ds03ExistingPendingDispute() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("DISPUTED"));
        when(taskMapper.raiseDispute(TASK_ID, "有争议")).thenReturn(1);
        when(disputeMapper.selectCount(any())).thenReturn(1L);
        stubVoWiring();

        assertNotNull(taskService.raiseDispute(UID, TASK_ID, "有争议"));
        verify(disputeMapper, never()).insert(any(com.baolong.wsw.entity.Dispute.class));
    }

    @Test
    @DisplayName("DS-04：发布人发起但没有接单方 → 不给「对方」发通知")
    void ds04NoCounterparty() {
        Task t = task();
        t.setStatus("DISPUTED");
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);
        when(taskMapper.raiseDispute(TASK_ID, "有争议")).thenReturn(1);
        when(disputeMapper.selectCount(any())).thenReturn(0L);
        stubVoWiring();

        assertNotNull(taskService.raiseDispute(PUB, TASK_ID, "有争议"));
        verify(notificationService, never()).pushTask(any(), any(), any(), any());
        verify(disputeMapper).insert(any(com.baolong.wsw.entity.Dispute.class));
    }

    @Test
    @DisplayName("DS-05：全成功 → 建争议单（冻结额记录当时报酬）+ 通知对方")
    void ds05RaiseDisputeSuccess() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("DISPUTED"));
        when(taskMapper.raiseDispute(TASK_ID, "有争议")).thenReturn(1);
        when(disputeMapper.selectCount(any())).thenReturn(0L);
        stubVoWiring();

        assertNotNull(taskService.raiseDispute(UID, TASK_ID, "有争议"));

        ArgumentCaptor<com.baolong.wsw.entity.Dispute> cap =
                ArgumentCaptor.forClass(com.baolong.wsw.entity.Dispute.class);
        verify(disputeMapper).insert(cap.capture());
        assertEquals("PENDING", cap.getValue().getStatus());
        assertEquals(100L, cap.getValue().getFrozenAmount());
        verify(notificationService).pushTask(eq(PUB), any(), any(), eq(TASK_ID));
    }

    // ====================================================== favorite / unfavorite

    @Test
    @DisplayName("FV-01：已收藏 → 幂等返回，不插入、不计数")
    void fv01AlreadyFavorited() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(favoriteMapper.selectOne(any())).thenReturn(new Favorite());

        taskService.favorite(UID, TASK_ID);

        verify(favoriteMapper, never()).insert(any(Favorite.class));
        verify(taskMapper, never()).incrFavor(any(), anyInt());
    }

    @Test
    @DisplayName("FV-02：未收藏 → 插入记录并 +1")
    void fv02NewFavorite() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(favoriteMapper.selectOne(any())).thenReturn(null);

        taskService.favorite(UID, TASK_ID);

        ArgumentCaptor<Favorite> cap = ArgumentCaptor.forClass(Favorite.class);
        verify(favoriteMapper).insert(cap.capture());
        assertEquals(UID, cap.getValue().getUserId());
        assertEquals("TASK", cap.getValue().getTargetType());
        assertEquals(TASK_ID, cap.getValue().getTargetId());
        verify(taskMapper).incrFavor(TASK_ID, 1);
    }

    @Test
    @DisplayName("FV-03：欠款逾期 → WalletService 直接拒绝收藏")
    void fv03DebtOverdueBlocksFavorite() {
        org.mockito.Mockito.doThrow(BizException.badRequest("欠款逾期"))
                .when(walletService).requireNotDebtOverdue(UID);

        assertEquals(40002, assertThrows(BizException.class,
                () -> taskService.favorite(UID, TASK_ID)).getCode());
        verify(favoriteMapper, never()).insert(any(Favorite.class));
    }

    @Test
    @DisplayName("UF-01：删除 1 行 → 计数 -1")
    void uf01DeletedDecrementsCount() {
        when(favoriteMapper.delete(any())).thenReturn(1);

        taskService.unfavorite(UID, TASK_ID);

        verify(taskMapper).incrFavor(TASK_ID, -1);
    }

    @Test
    @DisplayName("UF-02：删除 0 行 → 不动计数（幂等）")
    void uf02NothingDeletedKeepsCount() {
        when(favoriteMapper.delete(any())).thenReturn(0);

        taskService.unfavorite(UID, TASK_ID);

        verify(taskMapper, never()).incrFavor(any(), anyInt());
    }

    // ============================================ 剩余可达分支补齐（条件覆盖补充）

    @Test
    @DisplayName("SB-02b 条件补充：需凭证且 images 直接为 null → 40002")
    void sb02bProofRequiredImagesNull() {
        Task t = claimedTask("IN_PROGRESS");
        t.setType("PICKUP");
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);

        assertEquals(40002, assertThrows(BizException.class,
                () -> taskService.submit(UID, TASK_ID, new TaskDto.SubmitReq("done", null))).getCode());
        verify(taskMapper, never()).submit(any(), any());
    }

    @Test
    @DisplayName("RJ-04b 条件补充：req 非 null 但 content 为 null → 用默认驳回文案")
    void rj04bReqPresentButContentNull() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("TO_CONFIRM"));
        when(taskMapper.reject(TASK_ID, PUB)).thenReturn(1);
        stubVoWiring();

        assertNotNull(taskService.reject(PUB, TASK_ID, new TaskDto.ConfirmReq(null, null)));

        verify(notificationService).pushTask(eq(TAKER), any(),
                eq("发布人认为交付不合格，请修改后重新提交"), eq(TASK_ID));
    }

    @Test
    @DisplayName("CL-13b 条件补充：归档记录没有责任方与原因 → 日志文案不带这两个片段")
    void cl13bArchiveWithoutCancelMeta() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        stubClaimPreconditions(1);
        TaskClaim c = cancelledClaim();
        c.setCancelBy(null);
        c.setCancelReason(null);
        when(claimMapper.selectOne(any())).thenReturn(c);
        when(claimMapper.reopenForClaim(TASK_ID, UID)).thenReturn(1);
        stubVoWiring();

        assertNotNull(taskService.claim(UID, TASK_ID, 4));

        ArgumentCaptor<com.baolong.wsw.entity.AdminOpLog> cap =
                ArgumentCaptor.forClass(com.baolong.wsw.entity.AdminOpLog.class);
        verify(adminOpLogMapper).insert(cap.capture());
        assertTrue(cap.getValue().getDetail().contains("任务 #100"));
        assertFalse(cap.getValue().getDetail().contains("责任方"));
        assertFalse(cap.getValue().getDetail().contains("原因="));
    }

    @Test
    @DisplayName("DS-05b 条件补充：selectCount 返回 null → 视为 0，仍正常建档")
    void ds05bSelectCountNull() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("DISPUTED"));
        when(taskMapper.raiseDispute(TASK_ID, "有争议")).thenReturn(1);
        when(disputeMapper.selectCount(any())).thenReturn(null);
        stubVoWiring();

        assertNotNull(taskService.raiseDispute(UID, TASK_ID, "有争议"));
        verify(disputeMapper).insert(any(com.baolong.wsw.entity.Dispute.class));
    }

    // ------------------------------ cancelByPublisher（任务域，同属本段状态机）

    @Test
    @DisplayName("CB-01：非发布人取消 → 40300")
    void cb01NotPublisher() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());

        assertEquals(40300, assertThrows(BizException.class,
                () -> taskService.cancelByPublisher(UID, TASK_ID, "不做了")).getCode());
    }

    @Test
    @DisplayName("CB-02：cancelByPublisher 影响 0 行 → 40901，不解冻")
    void cb02ZeroRows() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(taskMapper.cancelByPublisher(TASK_ID, PUB, "不做了")).thenReturn(0);

        assertEquals(40901, assertThrows(BizException.class,
                () -> taskService.cancelByPublisher(PUB, TASK_ID, "不做了")).getCode());
        verify(walletService, never()).unfreeze(any(), anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("CB-03：已被接单的取消 → 解冻（冻结额为负时按 0 处理）+ 通知接单方 + 刷新信誉")
    void cb03CancelSuccessWithClaimant() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(claimedTask("IN_PROGRESS"));
        when(taskMapper.cancelByPublisher(TASK_ID, PUB, "不做了")).thenReturn(1);
        when(walletService.heldForTask(PUB, TASK_ID)).thenReturn(-5L);
        stubVoWiring();

        assertNotNull(taskService.cancelByPublisher(PUB, TASK_ID, "不做了"));

        verify(claimMapper).cancel(TASK_ID, "不做了", "PUBLISHER");
        verify(walletService).unfreeze(eq(PUB), eq(0L), any(), eq(TASK_ID), any(), any(), eq(TASK_ID));
        verify(notificationService).pushTask(eq(TAKER), any(), any(), eq(TASK_ID));
        verify(creditService).refresh(TAKER);
    }

    @Test
    @DisplayName("CB-04：无人接单的取消 → 不通知、不刷新接单方信誉")
    void cb04CancelSuccessWithoutClaimant() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(taskMapper.cancelByPublisher(TASK_ID, PUB, "不做了")).thenReturn(1);
        when(walletService.heldForTask(PUB, TASK_ID)).thenReturn(100L);
        stubVoWiring();

        assertNotNull(taskService.cancelByPublisher(PUB, TASK_ID, "不做了"));

        verify(notificationService, never()).pushTask(any(), any(), any(), any());
        verify(creditService, never()).refresh(any());
        verify(walletService).unfreeze(eq(PUB), eq(100L), any(), eq(TASK_ID), any(), any(), eq(TASK_ID));
    }
}
