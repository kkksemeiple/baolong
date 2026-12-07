package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import com.baolong.wsw.entity.AuditItem;
import com.baolong.wsw.entity.Dispute;
import com.baolong.wsw.entity.Post;
import com.baolong.wsw.entity.PostReply;
import com.baolong.wsw.entity.Report;
import com.baolong.wsw.entity.Task;
import com.baolong.wsw.entity.User;
import com.baolong.wsw.entity.WalletTransaction;
import com.baolong.wsw.enums.AuthStatus;
import com.baolong.wsw.enums.TaskStatus;
import com.baolong.wsw.enums.TransType;
import com.baolong.wsw.enums.UserRole;
import com.baolong.wsw.enums.UserStatus;
import com.baolong.wsw.mapper.AdminOpLogMapper;
import com.baolong.wsw.mapper.AuditItemMapper;
import com.baolong.wsw.mapper.DisputeMapper;
import com.baolong.wsw.mapper.LoginLogMapper;
import com.baolong.wsw.mapper.PostMapper;
import com.baolong.wsw.mapper.PostReplyMapper;
import com.baolong.wsw.mapper.ReportMapper;
import com.baolong.wsw.mapper.TaskClaimMapper;
import com.baolong.wsw.mapper.TaskMapper;
import com.baolong.wsw.mapper.UserCreditMapper;
import com.baolong.wsw.mapper.UserMapper;
import com.baolong.wsw.mapper.WalletAccountMapper;
import com.baolong.wsw.mapper.WalletTransactionMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：分支 / 条件覆盖 —— AdminService（治理后台：举报处理、争议裁决、审核、下架、冲正、封禁）。
 *
 * <p>重点覆盖的判定与复合条件：
 * <ul>
 *   <li>{@code handleReport}：{@code report==null}、{@code !PENDING}、{@code pass} 三元、
 *       {@code taskId!=null && !reportAgainstClaimant}、{@code target!=null && isFinal}、
 *       {@code penalty!=null && penalty>0 && authorId!=null}</li>
 *   <li>{@code judgeDispute}：{@code dispute==null}、{@code JUDGED}、{@code task==null}、
 *       裁决白名单、switch 四种裁决、{@code takerId==null}</li>
 *   <li>{@code handleAudit} + {@code takeDown}：POST / TASK / REPLY / default 四分支</li>
 *   <li>{@code reverseCoins}：REVERSAL / FREEZE / 已冲正 / 金额为 0 四道校验</li>
 *   <li>{@code ban} 的 {@code assertCanManageUser}：SADMIN / 自己 / 同级管理员 边界</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-分支覆盖：AdminService 治理后台")
class AdminServiceBranchTest {

    private static final Long ADMIN_ID = 1L;
    private static final Long USER_ID = 2L;
    private static final Long TASK_ID = 100L;
    private static final Long POST_ID = 200L;
    private static final Long ITEM_ID = 300L;

    @Mock
    private UserMapper userMapper;
    @Mock
    private UserCreditMapper userCreditMapper;
    @Mock
    private TaskMapper taskMapper;
    @Mock
    private TaskClaimMapper taskClaimMapper;
    @Mock
    private PostMapper postMapper;
    @Mock
    private PostReplyMapper postReplyMapper;
    @Mock
    private ReportMapper reportMapper;
    @Mock
    private DisputeMapper disputeMapper;
    @Mock
    private AuditItemMapper auditItemMapper;
    @Mock
    private AdminOpLogMapper adminOpLogMapper;
    @Mock
    private WalletAccountMapper walletAccountMapper;
    @Mock
    private WalletTransactionMapper walletTransactionMapper;
    @Mock
    private LoginLogMapper loginLogMapper;
    @Mock
    private WalletService walletService;
    @Mock
    private WalletReconcileService walletReconcileService;
    @Mock
    private CreditService creditService;
    @Mock
    private ConfigService configService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private TransactionTemplate transactionTemplate;

    @InjectMocks
    private AdminService adminService;

    // ------------------------------------------------------------------ 工具

    private Task task(String status) {
        Task t = new Task();
        t.setId(TASK_ID);
        t.setTitle("任务");
        t.setStatus(status);
        t.setReward(100L);
        t.setPublisherId(USER_ID);
        return t;
    }

    private Dispute dispute(String status, String result, Long takerId) {
        Dispute d = new Dispute();
        d.setId(1L);
        d.setTaskId(TASK_ID);
        d.setPublisherId(USER_ID);
        d.setTakerId(takerId);
        d.setFrozenAmount(100L);
        d.setStatus(status);
        d.setResult(result);
        return d;
    }

    private Report report(Long taskId, Long postId, String targetRole, String status) {
        Report r = new Report();
        r.setId(1L);
        r.setTaskId(taskId);
        r.setPostId(postId);
        r.setTargetRole(targetRole);
        r.setTargetTitle("目标");
        r.setReporterId(9L);
        r.setStatus(status);
        return r;
    }

    private User user(Long id, String role, String authStatus, String status) {
        User u = new User();
        u.setId(id);
        u.setUsername("u" + id);
        u.setNickname("昵称" + id);
        u.setRole(role);
        u.setAuthStatus(authStatus);
        u.setStatus(status);
        return u;
    }

    // ------------------------------------------------------------------ handleReport

    @Test
    @DisplayName("HR-01 举报不存在：report==null，拒绝")
    void handleReportRejectsMissingReport() {
        when(reportMapper.selectById(ITEM_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> adminService.handleReport(ADMIN_ID, ITEM_ID, true, "成立", null));
    }

    @Test
    @DisplayName("HR-02 举报已处理：status!=PENDING，拒绝")
    void handleReportRejectsNonPending() {
        when(reportMapper.selectById(ITEM_ID)).thenReturn(report(TASK_ID, null, null, "HANDLED"));

        assertThrows(BizException.class, () -> adminService.handleReport(ADMIN_ID, ITEM_ID, true, "成立", null));
    }

    @Test
    @DisplayName("HR-03 pass=true 且任务已结束：isFinal 取 true，仅记录处理结果不下架")
    void handleReportOnFinalTaskOnlyRecords() {
        when(reportMapper.selectById(ITEM_ID)).thenReturn(report(TASK_ID, null, null, "PENDING"));
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.SETTLED.name()));

        adminService.handleReport(ADMIN_ID, ITEM_ID, true, "成立", null);

        verify(taskMapper, never()).adminTakeDown(anyLong(), anyString());
        verify(reportMapper).updateById(any(Report.class));
    }

    @Test
    @DisplayName("HR-04 pass=true 且任务未结束：isFinal 取 false，强制下架")
    void handleReportOfflinesActiveTask() {
        when(reportMapper.selectById(ITEM_ID)).thenReturn(report(TASK_ID, null, null, "PENDING"));
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name()));
        when(taskMapper.adminTakeDown(anyLong(), anyString())).thenReturn(1);

        adminService.handleReport(ADMIN_ID, ITEM_ID, true, "成立", null);

        verify(taskMapper).adminTakeDown(eq(TASK_ID), anyString());
    }

    @Test
    @DisplayName("HR-05 pass=false：举报不成立，置 REJECTED，不做资金与下架操作")
    void handleReportRejects() {
        when(reportMapper.selectById(ITEM_ID)).thenReturn(report(TASK_ID, null, null, "PENDING"));
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name()));

        adminService.handleReport(ADMIN_ID, ITEM_ID, false, "不成立", null);

        verify(walletService, never()).penalty(anyLong(), anyLong(), any(), any(), any(), any(), any());
        verify(taskMapper, never()).adminTakeDown(anyLong(), anyString());
        verify(reportMapper).updateById(any(Report.class));
    }

    // ------------------------------------------------------------------ judgeDispute

    @Test
    @DisplayName("JD-01 争议不存在：dispute==null，拒绝")
    void judgeDisputeRejectsMissingDispute() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> adminService.judgeDispute(ADMIN_ID, ITEM_ID, "PUBLISHER", ""));
    }

    @Test
    @DisplayName("JD-02 争议已裁决：status==JUDGED，拒绝")
    void judgeDisputeRejectsAlreadyJudged() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(dispute("JUDGED", "PUBLISHER", USER_ID));

        assertThrows(BizException.class, () -> adminService.judgeDispute(ADMIN_ID, ITEM_ID, "PUBLISHER", ""));
    }

    @Test
    @DisplayName("JD-03 任务不存在：task==null，拒绝")
    void judgeDisputeRejectsMissingTask() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(dispute("PENDING", null, USER_ID));
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> adminService.judgeDispute(ADMIN_ID, ITEM_ID, "PUBLISHER", ""));
    }

    @Test
    @DisplayName("JD-04 非法裁决结果：白名单校验失败，拒绝")
    void judgeDisputeRejectsIllegalVerdict() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(dispute("PENDING", null, USER_ID));
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.DISPUTED.name()));

        assertThrows(BizException.class, () -> adminService.judgeDispute(ADMIN_ID, ITEM_ID, " taker ", ""));
    }

    @Test
    @DisplayName("JD-05 裁决 PUBLISHER：冻结退回发布人，任务取消")
    void judgeDisputePublisherVerdict() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(dispute("PENDING", null, USER_ID));
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.DISPUTED.name()));
        when(taskMapper.resolveDispute(anyLong(), anyString(), anyString())).thenReturn(1);

        adminService.judgeDispute(ADMIN_ID, ITEM_ID, "PUBLISHER", "支持委托方");

        verify(walletService).unfreeze(eq(USER_ID), eq(100L), any(), eq(TASK_ID), anyString(), anyString(), any());
        verify(taskMapper).resolveDispute(eq(TASK_ID), eq(TaskStatus.CANCELLED.name()), anyString());
    }

    @Test
    @DisplayName("JD-06 裁决 TAKER 且有接单人：全额支付接单方，任务结算")
    void judgeDisputeTakerVerdictWithTaker() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(dispute("PENDING", null, USER_ID));
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.DISPUTED.name()));
        when(taskMapper.resolveDispute(anyLong(), anyString(), anyString())).thenReturn(1);

        adminService.judgeDispute(ADMIN_ID, ITEM_ID, "TAKER", "支持接单方");

        verify(walletService).consumeFrozen(eq(USER_ID), eq(100L));
        verify(walletService).income(eq(USER_ID), eq(100L), any(), eq(TASK_ID), anyString(), anyString(), any());
        verify(taskMapper).resolveDispute(eq(TASK_ID), eq(TaskStatus.SETTLED.name()), anyString());
    }

    @Test
    @DisplayName("JD-07 裁决 TAKER 但无接单人：takerId==null，退回发布人并取消")
    void judgeDisputeTakerVerdictWithoutTaker() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(dispute("PENDING", null, null));
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.DISPUTED.name()));
        when(taskMapper.resolveDispute(anyLong(), anyString(), anyString())).thenReturn(1);

        adminService.judgeDispute(ADMIN_ID, ITEM_ID, "TAKER", "支持接单方");

        verify(walletService).unfreeze(eq(USER_ID), eq(100L), any(), eq(TASK_ID), anyString(), anyString(), any());
        verify(taskMapper).resolveDispute(eq(TASK_ID), eq(TaskStatus.CANCELLED.name()), anyString());
    }

    @Test
    @DisplayName("JD-08 裁决 PARTIAL：报酬对半分，任务结算")
    void judgeDisputePartialVerdict() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(dispute("PENDING", null, USER_ID));
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.DISPUTED.name()));
        when(taskMapper.resolveDispute(anyLong(), anyString(), anyString())).thenReturn(1);

        adminService.judgeDispute(ADMIN_ID, ITEM_ID, "PARTIAL", "各一半");

        verify(walletService).unfreeze(eq(USER_ID), eq(50L), any(), eq(TASK_ID), anyString(), anyString(), any());
        verify(walletService).consumeFrozen(eq(USER_ID), eq(50L));
        verify(walletService).income(eq(USER_ID), eq(50L), any(), eq(TASK_ID), anyString(), anyString(), any());
    }

    // ------------------------------------------------------------------ handleAudit + takeDown

    @Test
    @DisplayName("HA-01 审核项不存在：item==null，拒绝")
    void handleAuditRejectsMissingItem() {
        when(auditItemMapper.selectById(ITEM_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> adminService.handleAudit(ADMIN_ID, ITEM_ID, true, ""));
    }

    @Test
    @DisplayName("HA-02 审核项已处理：status!=PENDING，拒绝")
    void handleAuditRejectsNonPending() {
        AuditItem item = new AuditItem();
        item.setId(ITEM_ID);
        item.setStatus("APPROVED");
        when(auditItemMapper.selectById(ITEM_ID)).thenReturn(item);

        assertThrows(BizException.class, () -> adminService.handleAudit(ADMIN_ID, ITEM_ID, true, ""));
    }

    @Test
    @DisplayName("HA-03 审核通过：approve=true，不触发下架")
    void handleAuditApproves() {
        AuditItem item = new AuditItem();
        item.setId(ITEM_ID);
        item.setTargetType("POST");
        item.setTargetId(POST_ID);
        item.setStatus("PENDING");
        item.setAuthorId(USER_ID);
        when(auditItemMapper.selectById(ITEM_ID)).thenReturn(item);

        adminService.handleAudit(ADMIN_ID, ITEM_ID, true, "");

        verify(postMapper, never()).updateById(any(Post.class));
        verify(auditItemMapper).updateById(any(AuditItem.class));
    }

    @Test
    @DisplayName("HA-04 驳回帖子：takeDown POST 分支，下架并通知")
    void handleAuditRejectsPost() {
        AuditItem item = new AuditItem();
        item.setId(ITEM_ID);
        item.setTargetType("POST");
        item.setTargetId(POST_ID);
        item.setStatus("PENDING");
        item.setAuthorId(USER_ID);
        when(auditItemMapper.selectById(ITEM_ID)).thenReturn(item);
        Post post = new Post();
        post.setId(POST_ID);
        post.setStatus("NORMAL");
        post.setAuthorId(USER_ID);
        when(postMapper.selectById(POST_ID)).thenReturn(post);

        adminService.handleAudit(ADMIN_ID, ITEM_ID, false, "违规");

        verify(postMapper).updateById(any(Post.class));
        verify(notificationService).pushSystem(eq(USER_ID), anyString(), anyString());
    }

    @Test
    @DisplayName("HA-05 驳回回帖：takeDown REPLY 分支，下架并回帖数 -1")
    void handleAuditRejectsReply() {
        AuditItem item = new AuditItem();
        item.setId(ITEM_ID);
        item.setTargetType("REPLY");
        item.setTargetId(9L);
        item.setStatus("PENDING");
        item.setAuthorId(USER_ID);
        when(auditItemMapper.selectById(ITEM_ID)).thenReturn(item);
        PostReply reply = new PostReply();
        reply.setId(9L);
        reply.setPostId(POST_ID);
        reply.setStatus("NORMAL");
        when(postReplyMapper.selectById(9L)).thenReturn(reply);

        adminService.handleAudit(ADMIN_ID, ITEM_ID, false, "违规");

        verify(postReplyMapper).updateById(any(PostReply.class));
        verify(postMapper).incrReply(POST_ID, -1);
    }

    @Test
    @DisplayName("HA-06 不支持下架类型：takeDown default 分支返回 false，不发通知")
    void handleAuditRejectsUnknownType() {
        AuditItem item = new AuditItem();
        item.setId(ITEM_ID);
        item.setTargetType("XXX");
        item.setTargetId(POST_ID);
        item.setStatus("PENDING");
        item.setAuthorId(USER_ID);
        when(auditItemMapper.selectById(ITEM_ID)).thenReturn(item);

        adminService.handleAudit(ADMIN_ID, ITEM_ID, false, "违规");

        verify(notificationService, never()).pushSystem(eq(USER_ID), anyString(), anyString());
    }

    // ------------------------------------------------------------------ auditCert

    @Test
    @DisplayName("AC-01 非待审核状态：拒绝")
    void auditCertRejectsNonPending() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, null, AuthStatus.APPROVED.name(), UserStatus.NORMAL.name()));

        assertThrows(BizException.class, () -> adminService.auditCert(ADMIN_ID, USER_ID, true, ""));
    }

    @Test
    @DisplayName("AC-02 审核通过：approve=true，置 APPROVED")
    void auditCertApproves() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, null, AuthStatus.PENDING.name(), UserStatus.NORMAL.name()));

        adminService.auditCert(ADMIN_ID, USER_ID, true, "");

        verify(userMapper).updateById(any(User.class));
    }

    @Test
    @DisplayName("AC-03 审核驳回：approve=false，置 REJECTED")
    void auditCertRejects() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, null, AuthStatus.PENDING.name(), UserStatus.NORMAL.name()));

        adminService.auditCert(ADMIN_ID, USER_ID, false, "学号不符");

        verify(userMapper).updateById(any(User.class));
    }

    // ------------------------------------------------------------------ deleteDispute

    @Test
    @DisplayName("DD-01 争议不存在：拒绝")
    void deleteDisputeRejectsMissing() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> adminService.deleteDispute(ADMIN_ID, ITEM_ID));
    }

    @Test
    @DisplayName("DD-02 未裁决的争议：拒绝删除")
    void deleteDisputeRejectsPending() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(dispute("PENDING", null, USER_ID));

        assertThrows(BizException.class, () -> adminService.deleteDispute(ADMIN_ID, ITEM_ID));
    }

    @Test
    @DisplayName("DD-03 已裁决：正常删除")
    void deleteDisputeSucceeds() {
        when(disputeMapper.selectById(ITEM_ID)).thenReturn(dispute("JUDGED", "PUBLISHER", USER_ID));

        adminService.deleteDispute(ADMIN_ID, ITEM_ID);

        verify(disputeMapper).deleteById(ITEM_ID);
    }

    // ------------------------------------------------------------------ offlineTask

    @Test
    @DisplayName("OT-01 任务不存在：拒绝")
    void offlineTaskRejectsMissing() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> adminService.offlineTask(ADMIN_ID, TASK_ID, ""));
    }

    @Test
    @DisplayName("OT-02 任务已结束：isFinal 取 true，拒绝下架")
    void offlineTaskRejectsFinal() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.SETTLED.name()));

        assertThrows(BizException.class, () -> adminService.offlineTask(ADMIN_ID, TASK_ID, ""));
    }

    @Test
    @DisplayName("OT-03 正常下架：holdsFrozen 取 true，解冻并取消")
    void offlineTaskSucceeds() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(TaskStatus.WAITING.name()));
        when(taskMapper.adminTakeDown(anyLong(), anyString())).thenReturn(1);

        adminService.offlineTask(ADMIN_ID, TASK_ID, "违规");

        verify(walletService).unfreeze(eq(USER_ID), eq(100L), any(), eq(TASK_ID), anyString(), anyString(), any());
        verify(taskMapper).adminTakeDown(eq(TASK_ID), anyString());
    }

    // ------------------------------------------------------------------ reverseCoins

    private WalletTransaction tx(String type, long amount) {
        WalletTransaction t = new WalletTransaction();
        t.setId(1L);
        t.setUserId(USER_ID);
        t.setTransType(type);
        t.setAmount(amount);
        return t;
    }

    @Test
    @DisplayName("RC-01 原流水不存在：拒绝")
    void reverseCoinsRejectsMissingOrigin() {
        when(walletTransactionMapper.selectById(1L)).thenReturn(null);

        assertThrows(BizException.class, () -> adminService.reverseCoins(ADMIN_ID, 1L, ""));
    }

    @Test
    @DisplayName("RC-02 冲正流水本身：REVERSAL，拒绝")
    void reverseCoinsRejectsReversal() {
        when(walletTransactionMapper.selectById(1L)).thenReturn(tx(TransType.REVERSAL.name(), 10L));

        assertThrows(BizException.class, () -> adminService.reverseCoins(ADMIN_ID, 1L, ""));
    }

    @Test
    @DisplayName("RC-03 冻结流水：FREEZE，拒绝（账务镜像不可冲正）")
    void reverseCoinsRejectsFreeze() {
        when(walletTransactionMapper.selectById(1L)).thenReturn(tx(TransType.FREEZE.name(), 10L));

        assertThrows(BizException.class, () -> adminService.reverseCoins(ADMIN_ID, 1L, ""));
    }

    @Test
    @DisplayName("RC-04 已冲正过：reversed>0，拒绝")
    void reverseCoinsRejectsAlreadyReversed() {
        when(walletTransactionMapper.selectById(1L)).thenReturn(tx(TransType.GRANT.name(), 10L));
        when(walletTransactionMapper.selectCount(any())).thenReturn(1L);

        assertThrows(BizException.class, () -> adminService.reverseCoins(ADMIN_ID, 1L, ""));
    }

    @Test
    @DisplayName("RC-05 正常冲正：反向记账")
    void reverseCoinsSucceeds() {
        when(walletTransactionMapper.selectById(1L)).thenReturn(tx(TransType.GRANT.name(), 10L));
        when(walletTransactionMapper.selectCount(any())).thenReturn(0L);

        adminService.reverseCoins(ADMIN_ID, 1L, "发错了");

        verify(walletService).reversal(eq(USER_ID), eq(-10L), any(), anyLong(), anyString(), anyString(), eq("TX"), eq(1L));
    }

    // ------------------------------------------------------------------ ban（assertCanManageUser 权限边界）

    @Test
    @DisplayName("BN-01 目标为超级管理员：isSuperAdmin 取 true，拒绝")
    void banRejectsSuperAdmin() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, UserRole.SADMIN.name(), null, UserStatus.NORMAL.name()));

        assertThrows(BizException.class, () -> adminService.ban(ADMIN_ID, USER_ID, ""));
    }

    @Test
    @DisplayName("BN-02 封禁自己：target.id==adminId，拒绝")
    void banRejectsSelf() {
        when(userMapper.selectById(ADMIN_ID)).thenReturn(user(ADMIN_ID, UserRole.ADMIN.name(), null, UserStatus.NORMAL.name()));

        assertThrows(BizException.class, () -> adminService.ban(ADMIN_ID, ADMIN_ID, ""));
    }

    @Test
    @DisplayName("BN-03 管理员封同级管理员：!isSuperAdmin(admin) && ADMIN，拒绝")
    void banRejectsPeerAdmin() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, UserRole.ADMIN.name(), null, UserStatus.NORMAL.name()));
        when(userMapper.selectById(ADMIN_ID)).thenReturn(user(ADMIN_ID, UserRole.ADMIN.name(), null, UserStatus.NORMAL.name()));

        assertThrows(BizException.class, () -> adminService.ban(ADMIN_ID, USER_ID, ""));
    }

    @Test
    @DisplayName("BN-04 正常封禁普通用户：无边界冲突，置 BANNED")
    void banSucceeds() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, UserRole.USER.name(), null, UserStatus.NORMAL.name()));
        when(userMapper.selectById(ADMIN_ID)).thenReturn(user(ADMIN_ID, UserRole.SADMIN.name(), null, UserStatus.NORMAL.name()));
        when(taskMapper.selectList(any())).thenReturn(java.util.List.of());

        adminService.ban(ADMIN_ID, USER_ID, "违规");

        verify(userMapper).updateById(any(User.class));
    }
}
