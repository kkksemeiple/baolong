package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import com.baolong.wsw.dto.MessageDto;
import com.baolong.wsw.entity.Conversation;
import com.baolong.wsw.entity.Task;
import com.baolong.wsw.mapper.ConversationMapper;
import com.baolong.wsw.mapper.MessageMapper;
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

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）——李浩铭模块「会话」核心逻辑。
 *
 * <p>被测方法：{@link MessageService#byTask(Long, Long)}（按任务取/建会话）
 * 与 {@link MessageService#ensureForTask(Long)}（接单后自动建会话）。
 * 这两处对应分工书 4.3 的验收标准 ①②③ 与答辩必答「会话 user_a/user_b 为什么取 min/max」，
 * 属于本模块最值得做基本路径测试的核心代码。
 *
 * <h3>一、byTask 控制流图</h3>
 * <pre>
 *   ① task == null ? ──T──▶ 404 任务不存在
 *        │F
 *   ② !party ? ──T────────▶ 40300 只有任务相关方才能发起会话
 *        │F
 *   ③ peerId = (publisher == me) ? claimant : publisher   ← 条件表达式
 *        │
 *   ④ peerId == null ? ─T─▶ 40002 任务还没有接单方
 *        │F
 *   ⑤ peerId == me ? ──T─▶ 40002 不能和自己聊天
 *        │F
 *   ⑥ findOrCreate: conversation != null ? ──F──▶ INSERT 新会话（userA=min, userB=max）
 *        │T                                      │
 *   ⑦ taskId != null &amp;&amp; taskId 变了 ? ─T─▶ updateById   │
 *        │F                                      │
 *        └──────────────┬───────────────────────┘
 *                       ▼
 *                    toVO 出参
 * </pre>
 *
 * <p>判定节点 7 个（①②③④⑤⑥⑦），<b>V(G) = 7 + 1 = 8</b>；
 * 用 E − N + 2 验算同为 8。取 8 条线性无关且<b>全部可行</b>的基本路径。
 * 注：② 的条件是复合短路表达式 {@code publisher==me || (claimant!=null && claimant==me)}，
 * ⑦ 也含 {@code &&}，按本仓库既有约定（见 WalletServiceBasisPathTest）每个 if/三元算 1 个判定节点；
 * 其短路子条件另外用 BP-03/BP-06 等用例做条件覆盖补充，不计入 V(G)。
 *
 * <h3>二、byTask 基本路径集</h3>
 * <pre>
 *   BP-01  ①T                              任务不存在
 *   BP-02  ①F ②T                          非任务相关方（验收③ 40300）
 *   BP-03  ①F ②F ③T ④T                   发布人自己，任务还没人接
 *   BP-04  ①F ②F ③T ④F ⑤T               自己接自己的单，不能和自己聊天
 *   BP-05  ①F ②F ③T ④F ⑤F ⑥F            发布人发起，新建会话（② 走左短路）
 *   BP-06  ①F ②F ③F ④F ⑤F ⑥F            接单方发起，新建会话（② 走右短路，验证 min/max）
 *   BP-07  ①F ②F ④F ⑤F ⑥T ⑦T            已有会话但关联任务变了 → updateById
 *   BP-08  ①F ②F ④F ⑤F ⑥T ⑦F            已有会话且任务没变 → 不写库
 * </pre>
 *
 * <h3>三、ensureForTask 控制流图</h3>
 * <pre>
 *   ① task == null || claimant == null || publisher == null ? ──T──▶ return
 *        │F
 *   ② publisher == claimant ? ──T──▶ return（自己接自己的单不建会话）
 *        │F
 *   ③ findOrCreate: conversation != null ? ──F──▶ INSERT
 *        │T
 *   ④ taskId != null &amp;&amp; taskId 变了 ? ──T──▶ updateById
 *        │F
 *        ▼ 结束
 * </pre>
 *
 * <p>判定节点 4 个，<b>V(G) = 5</b>：EF-01(①T) / EF-02(①F②T) / EF-03(①F②F③F)
 * / EF-04(①F②F③T④T) / EF-05(①F②F③T④F)。另加 EF-01b、EF-01c 覆盖 ① 的两个短路子条件。
 *
 * <p>Mapper 全部用 Mockito 打桩：这里只验证<b>服务层的控制流与调用顺序</b>，
 * 会话唯一约束、SQL 条件 UPDATE 的原子性属于集成测试范围（见 ApiFlowIT）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-基本路径：MessageService 会话建立")
class MessageServiceBasisPathTest {

    private static final Long TASK_ID = 100L;
    private static final Long PUBLISHER = 10L;
    private static final Long CLAIMANT = 20L;

    @Mock private ConversationMapper conversationMapper;
    @Mock private MessageMapper messageMapper;
    @Mock private TaskMapper taskMapper;
    @Mock private UserMapper userMapper;
    @Mock private UserCreditMapper userCreditMapper;

    @InjectMocks private MessageService messageService;

    private Task task(Long publisher, Long claimant) {
        Task t = new Task();
        t.setId(TASK_ID);
        t.setTitle("帮取快递");
        t.setPublisherId(publisher);
        t.setClaimantId(claimant);
        return t;
    }

    private Conversation conv(Long taskId) {
        Conversation c = new Conversation();
        c.setId(500L);
        c.setUserA(PUBLISHER);
        c.setUserB(CLAIMANT);
        c.setTaskId(taskId);
        c.setLastMessage("你好");
        c.setLastMessageAt(LocalDateTime.now());
        return c;
    }

    /** 让新建的会话带上 id，避免 toVO 里以 null id 拼查询条件 */
    private void stubInsertAssignsId() {
        when(conversationMapper.insert(any(Conversation.class))).thenAnswer(inv -> {
            Conversation c = inv.getArgument(0);
            c.setId(500L);
            return 1;
        });
    }

    /** byTask 成功路径会走到 toVO，把出参装配需要的三个查询打桩（peer 为 null 走缺省分支） */
    private void stubVoWiring(Task t) {
        when(taskMapper.selectById(anyLong())).thenReturn(t);
        when(userMapper.selectById(anyLong())).thenReturn(null);
        when(messageMapper.selectCount(any())).thenReturn(0L);
    }

    private Conversation capturedInsert() {
        ArgumentCaptor<Conversation> captor = ArgumentCaptor.forClass(Conversation.class);
        verify(conversationMapper).insert(captor.capture());
        return captor.getValue();
    }

    // ======================================================== byTask  V(G) = 8

    @Test
    @DisplayName("BP-01 ①T：任务不存在 → 40400，且不碰会话表")
    void bp01TaskNotFound() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> messageService.byTask(PUBLISHER, TASK_ID));

        assertEquals(40400, ex.getCode());
        assertTrue(ex.getMessage().contains("任务不存在"));
        verify(conversationMapper, never()).selectOne(any());
    }

    @Test
    @DisplayName("BP-02 ①F②T：非任务相关方 → 40300（验收标准③）")
    void bp02OutsiderForbidden() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(PUBLISHER, CLAIMANT));

        BizException ex = assertThrows(BizException.class,
                () -> messageService.byTask(999L, TASK_ID));

        assertEquals(40300, ex.getCode(), "分工书要求非相关方建会话返回 40300");
        assertTrue(ex.getMessage().contains("只有任务相关方"));
        verify(conversationMapper, never()).selectOne(any());
    }

    @Test
    @DisplayName("BP-02b 条件补充：路人访问「还没人接」的任务 → claimantId==null 走 && 右短路，仍返回 40300")
    void bp02bOutsiderWhenNobodyClaimedYet() {
        // 补齐 byTask L77 短路表达式里 (claimantId != null) 取 false 的分支
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(PUBLISHER, null));

        BizException ex = assertThrows(BizException.class,
                () -> messageService.byTask(999L, TASK_ID));

        assertEquals(40300, ex.getCode());
        verify(conversationMapper, never()).selectOne(any());
    }

    @Test
    @DisplayName("BP-03 ①F②F③T④T：发布人自己点，任务还没接单方 → 40002")
    void bp03NoClaimantYet() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(PUBLISHER, null));

        BizException ex = assertThrows(BizException.class,
                () -> messageService.byTask(PUBLISHER, TASK_ID));

        assertEquals(40002, ex.getCode());
        assertTrue(ex.getMessage().contains("还没有接单方"));
        // party 靠 ② 的左短路成立，但 peerId 为空，必须在建会话之前拦住
        verify(conversationMapper, never()).selectOne(any());
    }

    @Test
    @DisplayName("BP-04 ①F②F③T④F⑤T：自己接自己的单 → 不能和自己聊天")
    void bp04CannotChatWithSelf() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(PUBLISHER, PUBLISHER));

        BizException ex = assertThrows(BizException.class,
                () -> messageService.byTask(PUBLISHER, TASK_ID));

        assertEquals(40002, ex.getCode());
        assertTrue(ex.getMessage().contains("不能和自己聊天"));
        verify(conversationMapper, never()).selectOne(any());
    }

    @Test
    @DisplayName("BP-05 ①F②F③T④F⑤F⑥F：发布人发起，新建会话，userA/userB 取 min/max")
    void bp05PublisherCreatesConversation() {
        Task t = task(PUBLISHER, CLAIMANT);
        stubVoWiring(t);
        when(conversationMapper.selectOne(any())).thenReturn(null);
        stubInsertAssignsId();

        MessageDto.ConversationVO vo = messageService.byTask(PUBLISHER, TASK_ID);

        assertNotNull(vo);
        Conversation inserted = capturedInsert();
        assertEquals(10L, inserted.getUserA(), "userA 恒为较小 id");
        assertEquals(20L, inserted.getUserB(), "userB 恒为较大 id");
        assertEquals(TASK_ID, inserted.getTaskId());
        verify(conversationMapper, never()).updateById(any(Conversation.class));
    }

    @Test
    @DisplayName("BP-06 ①F②F③F④F⑤F⑥F：接单方发起，party 走右短路，min/max 仍归一")
    void bp06ClaimantCreatesConversationWithMinMax() {
        Task t = task(PUBLISHER, CLAIMANT);
        stubVoWiring(t);
        when(conversationMapper.selectOne(any())).thenReturn(null);
        stubInsertAssignsId();

        messageService.byTask(CLAIMANT, TASK_ID);

        // 入参顺序是 (20, 10)，但落库仍是 (10, 20)：答辩必答「为什么取 min/max」的可执行证明
        Conversation inserted = capturedInsert();
        assertEquals(10L, inserted.getUserA());
        assertEquals(20L, inserted.getUserB());
        assertEquals(TASK_ID, inserted.getTaskId());
    }

    @Test
    @DisplayName("BP-07 ①F②F④F⑤F⑥T⑦T：已有会话但换了任务 → 只改 task_id，不重复插入")
    void bp07ExistingConversationRefreshesTaskId() {
        Task t = task(PUBLISHER, CLAIMANT);
        stubVoWiring(t);
        when(conversationMapper.selectOne(any())).thenReturn(conv(999L));

        messageService.byTask(PUBLISHER, TASK_ID);

        ArgumentCaptor<Conversation> captor = ArgumentCaptor.forClass(Conversation.class);
        verify(conversationMapper).updateById(captor.capture());
        assertEquals(TASK_ID, captor.getValue().getTaskId(), "task_id 留痕为最近一次相关任务");
        verify(conversationMapper, never()).insert(any(Conversation.class));
    }

    @Test
    @DisplayName("BP-08 ①F②F④F⑤F⑥T⑦F：已有会话且任务未变 → 完全不写库（幂等）")
    void bp08ExistingConversationIsNoOp() {
        Task t = task(PUBLISHER, CLAIMANT);
        stubVoWiring(t);
        when(conversationMapper.selectOne(any())).thenReturn(conv(TASK_ID));

        messageService.byTask(PUBLISHER, TASK_ID);

        verify(conversationMapper, never()).insert(any(Conversation.class));
        verify(conversationMapper, never()).updateById(any(Conversation.class));
    }

    // =============================================== ensureForTask  V(G) = 5

    @Test
    @DisplayName("EF-01 ①T（task==null）：任务不存在，直接返回")
    void ef01TaskNull() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);

        messageService.ensureForTask(TASK_ID);

        verify(conversationMapper, never()).selectOne(any());
        verify(conversationMapper, never()).insert(any(Conversation.class));
    }

    @Test
    @DisplayName("EF-01b ①T 子条件（claimant==null）：还没接单，不应自动建会话")
    void ef01bClaimantNull() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(PUBLISHER, null));

        messageService.ensureForTask(TASK_ID);

        verify(conversationMapper, never()).selectOne(any());
    }

    @Test
    @DisplayName("EF-01c ①T 子条件（publisher==null）：脏数据，直接返回")
    void ef01cPublisherNull() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(null, CLAIMANT));

        messageService.ensureForTask(TASK_ID);

        verify(conversationMapper, never()).selectOne(any());
    }

    @Test
    @DisplayName("EF-02 ①F②T：发布人与接单人是同一人，不建会话")
    void ef02SelfClaim() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(PUBLISHER, PUBLISHER));

        messageService.ensureForTask(TASK_ID);

        verify(conversationMapper, never()).selectOne(any());
        verify(conversationMapper, never()).insert(any(Conversation.class));
    }

    @Test
    @DisplayName("EF-03 ①F②F③F：接单成功且无历史会话 → 自动 INSERT（验收标准②）")
    void ef03CreatesConversationAfterClaim() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(PUBLISHER, CLAIMANT));
        when(conversationMapper.selectOne(any())).thenReturn(null);

        messageService.ensureForTask(TASK_ID);

        Conversation inserted = capturedInsert();
        assertEquals(10L, inserted.getUserA());
        assertEquals(20L, inserted.getUserB());
        assertEquals(TASK_ID, inserted.getTaskId());
        verify(conversationMapper, never()).updateById(any(Conversation.class));
    }

    @Test
    @DisplayName("EF-04 ①F②F③T④T：已有会话、关联任务变了 → 刷新 task_id")
    void ef04RefreshesTaskId() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(PUBLISHER, CLAIMANT));
        when(conversationMapper.selectOne(any())).thenReturn(conv(999L));

        messageService.ensureForTask(TASK_ID);

        ArgumentCaptor<Conversation> captor = ArgumentCaptor.forClass(Conversation.class);
        verify(conversationMapper).updateById(captor.capture());
        assertEquals(TASK_ID, captor.getValue().getTaskId());
        verify(conversationMapper, never()).insert(any(Conversation.class));
    }

    @Test
    @DisplayName("EF-05 ①F②F③T④F：已有同任务会话 → 幂等，什么都不做")
    void ef05IdempotentWhenTaskIdUnchanged() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(PUBLISHER, CLAIMANT));
        when(conversationMapper.selectOne(any())).thenReturn(conv(TASK_ID));

        messageService.ensureForTask(TASK_ID);

        verify(conversationMapper, never()).insert(any(Conversation.class));
        verify(conversationMapper, never()).updateById(any(Conversation.class));
    }
}
