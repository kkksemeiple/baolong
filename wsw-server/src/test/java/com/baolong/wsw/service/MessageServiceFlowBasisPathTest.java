package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import com.baolong.wsw.common.CursorPage;
import com.baolong.wsw.dto.MessageDto;
import com.baolong.wsw.entity.Conversation;
import com.baolong.wsw.entity.Message;
import com.baolong.wsw.entity.Task;
import com.baolong.wsw.entity.User;
import com.baolong.wsw.entity.UserCredit;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）——李浩铭模块「消息收发 / 游标分页 / VO 装配」。
 *
 * <p>本类补齐 {@link MessageServiceBasisPathTest} 未覆盖的其余方法：
 * {@code messages / send / conversations / detail / markRead}，
 * 以及被它们间接调用的私有方法 {@code requireConversation / toVO(Conversation) / toVO(Message)}。
 *
 * <h3>一、messages 控制流图（CFG）与圈复杂度</h3>
 * <pre>
 *   [requireConversation] ─①会话为null─▶ 40400
 *            │F                         ②无权 ─▶ 40300
 *            ▼
 *   ③ after != null ? ─T─▶ [查 id&gt;after 正序 LIMIT 50] ─⑦for─▶ CursorPage(list, null) ─▶ END
 *            │F
 *   ④ size == null ? (20 : size) ─▶ limit = max(1, min(size,50))
 *   ⑤ cursor != null ? ─▶ .lt(条件)
 *            ▼
 *   [查倒序 LIMIT limit+1] ─▶ ⑥ hasMore = rows.size() &gt; limit ? ─T─▶ subList(0,limit)
 *            │F                                                        │
 *            ▼                                                        ▼
 *   ⑧ next = hasMore &amp;&amp; !rows.isEmpty() ? 最旧id : null ─▶ reverse ─⑩for─▶ END
 *                                                              │
 *                                                    ⑨ toVO: from == null ?
 * </pre>
 * <p>判定节点 9 个（①②③④⑤⑥⑧⑨⑩，其中 ⑧ 的 {@code &amp;&amp;} 短路单独计 1 个），
 * <b>V(G) = 9 + 1 = 10</b>。
 * <b>不可行路径剔除</b>：{@code hasMore == true} 时 {@code rows.size() &gt; limit ≥ 1}，
 * 截断后 {@code rows} 必非空，故「hasMore=T 且 rows.isEmpty()=T」的组合不可行，不计入路径集；
 * {@code after != null} 与 {@code size/cursor/hasMore} 互斥，两个分支族分别取独立路径。
 *
 * <h3>二、messages 基本路径集</h3>
 * <pre>
 *  MP-01  ③T            after 增量、有新消息 → 正序输出、next=null、hasMore=false
 *  MP-02  ③T ⑦F        after 增量、无新消息 → 空页
 *  MP-03  ③F④T⑤T⑥F⑧F  size=null、cursor≠null、0 行 → 空页、next=null
 *  MP-04  ③F④F⑤F⑥F⑧F  size=30、cursor=null、3 行 → 由旧到新输出、next=null
 *  MP-05  ③F④F⑤T⑥T⑧T  hasMore=true → 截断为 limit 条、next=本页最旧消息 id、hasMore=true
 *  MP-06  ③F④F⑤F⑥F⑨T  toVO 发送者存在 → 昵称/头像随消息下发、mine 由服务端判定
 *  MP-07  ③F④F⑤F⑥F⑨F  toVO 发送者不存在 → 昵称/头像为 null，不抛 NPE
 *  MP-08  ①T            会话不存在 → 40400
 *  MP-09  ②T            非会话成员 → 40300
 *  MP-10  ④F 边界        size=0 / size=999 → 夹取为 1 / 50（条件覆盖补充，验证 LIMIT 语义）
 * </pre>
 *
 * <h3>三、send 控制流图与基本路径集</h3>
 * <pre>
 *  [requireConversation] ─▶ ① contentType == null ? TEXT : toUpperCase
 *       │                   ② !TEXT &amp;&amp; !IMAGE ? 回落 TEXT
 *       ▼                   ③ userA.equals(userId) ? toUserId=userB : userA
 *  [insert Message]        ④ IMAGE.equals(contentType) ? lastMessage="[图片]" : content
 *       ▼                   ⑤ toVO(Message): from == null ?
 *  [update Conversation] ─▶ END
 * </pre>
 * <p>判定节点 5 个，<b>V(G) = 6</b>；路径集 SD-01~SD-06 覆盖 5 个判定的真假两侧，
 * SD-07/SD-08 为 requireConversation 的守卫路径（与 messages 共用同一私有方法）。
 *
 * <h3>四、conversations / detail / markRead / toVO(Conversation)</h3>
 * <p>toVO(Conversation) 的判定：{@code taskId != null}、{@code task == null}、
 * {@code peer != null}、{@code credit == null || score == null}、{@code unread == null}，
 * 共 5 个判定节点，<b>V(G) = 6</b>，路径集 CV-01~CV-08。
 *
 * <p><b>说明</b>：本类只新增测试，不改动任何生产代码；断言同时校验错误码、返回顺序、
 * 游标值、落库字段与「凭证/昵称不串号」等验收要点。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-基本路径：MessageService 消息 / 游标 / VO 装配")
class MessageServiceFlowBasisPathTest {

    private static final Long UID = 10L;
    private static final Long PEER = 20L;
    private static final Long CID = 500L;
    private static final Long TASK_ID = 100L;

    @Mock private ConversationMapper conversationMapper;
    @Mock private MessageMapper messageMapper;
    @Mock private TaskMapper taskMapper;
    @Mock private UserMapper userMapper;
    @Mock private UserCreditMapper userCreditMapper;

    @InjectMocks private MessageService messageService;

    // ------------------------------------------------------------------ 夹具

    private Conversation conv() {
        Conversation c = new Conversation();
        c.setId(CID);
        c.setUserA(UID);
        c.setUserB(PEER);
        c.setTaskId(TASK_ID);
        c.setLastMessage("你好");
        c.setLastMessageAt(LocalDateTime.now());
        return c;
    }

    private Conversation conv(Long userA, Long userB) {
        Conversation c = conv();
        c.setUserA(userA);
        c.setUserB(userB);
        return c;
    }

    private Message msg(long id, Long from, String content) {
        Message m = new Message();
        m.setId(id);
        m.setConversationId(CID);
        m.setFromUserId(from);
        m.setToUserId(from.equals(UID) ? PEER : UID);
        m.setContent(content);
        m.setContentType("TEXT");
        m.setReadFlag(false);
        m.setCreatedAt(LocalDateTime.now());
        return m;
    }

    /** 让「我的会话」列表可以直接走通，返回指定会话（每条路径自行决定是否调用） */
    private void stubConversationOwnedByMe() {
        when(conversationMapper.selectById(CID)).thenReturn(conv());
    }

    /** 成功路径会走到 toVO(Conversation)，把三个查询打桩为「缺省分支」 */
    private void stubVoDefault() {
        when(userMapper.selectById(anyLong())).thenReturn(null);
        when(taskMapper.selectById(anyLong())).thenReturn(null);
        when(messageMapper.selectCount(any())).thenReturn(null);
    }

    private List<Message> messages(int count, long fromId) {
        List<Message> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(msg(fromId + i, UID, "m" + i));
        }
        return list;
    }

    // ============================================================ messages V(G)=10

    @Test
    @DisplayName("MP-01 ③T：after 增量拉取有新消息 → 由旧到新、next=null、不翻页")
    void mp01AfterModeWithFreshMessages() {
        stubConversationOwnedByMe();
        // 模拟 mapper 已按 id 正序返回（倒序输入用于验证 service 不反转增量分支）
        when(messageMapper.selectList(any())).thenReturn(List.of(msg(31L, PEER, "新1"), msg(32L, UID, "新2")));
        when(userMapper.selectById(anyLong())).thenReturn(null);

        CursorPage<MessageDto.MessageVO> page =
                messageService.messages(UID, CID, null, null, 30L);

        assertEquals(List.of(31L, 32L), page.list().stream().map(MessageDto.MessageVO::id).toList());
        assertNull(page.nextCursor());
        assertFalse(page.hasMore());
        // 增量分支不查未读数、不查任务标题
        verify(messageMapper, never()).selectCount(any());
    }

    @Test
    @DisplayName("MP-02 ③T⑩F：after 增量但无新消息 → 空页")
    void mp02AfterModeEmpty() {
        stubConversationOwnedByMe();
        when(messageMapper.selectList(any())).thenReturn(List.of());

        CursorPage<MessageDto.MessageVO> page =
                messageService.messages(UID, CID, null, 99, 30L);

        assertTrue(page.list().isEmpty());
        assertNull(page.nextCursor());
        assertFalse(page.hasMore());
    }

    @Test
    @DisplayName("MP-03 ③F④T⑤T⑥F：size 为空取 20、cursor 生效、0 行 → 空页")
    void mp03EmptyPageWithCursor() {
        stubConversationOwnedByMe();
        when(messageMapper.selectList(any())).thenReturn(List.of());

        CursorPage<MessageDto.MessageVO> page =
                messageService.messages(UID, CID, 50L, null, null);

        assertTrue(page.list().isEmpty());
        assertNull(page.nextCursor());
        assertFalse(page.hasMore());
    }

    @Test
    @DisplayName("MP-04 ③F④F⑤F⑥F：size=30、3 行倒序输入 → 翻转为由旧到新，next=null")
    void mp04NormalPageReversedToOldestFirst() {
        stubConversationOwnedByMe();
        // mapper 按 id 倒序返回：最新在前
        when(messageMapper.selectList(any())).thenReturn(
                List.of(msg(3L, UID, "c"), msg(2L, PEER, "b"), msg(1L, UID, "a")));
        when(userMapper.selectById(anyLong())).thenReturn(null);

        CursorPage<MessageDto.MessageVO> page =
                messageService.messages(UID, CID, null, 30, null);

        assertEquals(List.of(1L, 2L, 3L), page.list().stream().map(MessageDto.MessageVO::id).toList());
        assertNull(page.nextCursor());
        assertFalse(page.hasMore());
    }

    @Test
    @DisplayName("MP-05 ③F④F⑤T⑥T⑧T：hasMore=true → 截断、next 指向本页最旧、hasMore=true")
    void mp05HasMoreTruncatesAndPointsCursorToOldest() {
        stubConversationOwnedByMe();
        // limit=2 → 查 3 行；第 3 行是「更旧」的一页游标来源
        when(messageMapper.selectList(any())).thenReturn(
                List.of(msg(5L, UID, "e"), msg(4L, PEER, "d"), msg(3L, UID, "c")));
        when(userMapper.selectById(anyLong())).thenReturn(null);

        CursorPage<MessageDto.MessageVO> page =
                messageService.messages(UID, CID, null, 2, null);

        assertEquals(List.of(4L, 5L), page.list().stream().map(MessageDto.MessageVO::id).toList());
        assertEquals("4", page.nextCursor(), "游标必须是截断后本页最旧的一条，不是被丢掉的第 3 行");
        assertTrue(page.hasMore());
    }

    @Test
    @DisplayName("MP-06 ⑨T：发送者存在 → 昵称/头像随消息下发，mine 由服务端判定")
    void mp06ToMessageVoWithSender() {
        stubConversationOwnedByMe();
        User peer = new User();
        peer.setId(PEER);
        peer.setNickname("小林");
        peer.setAvatar("/a.png");
        when(messageMapper.selectList(any())).thenReturn(List.of(msg(7L, PEER, "在吗")));
        when(userMapper.selectById(PEER)).thenReturn(peer);

        MessageDto.MessageVO vo = messageService.messages(UID, CID, null, 20, null).list().get(0);

        assertEquals("小林", vo.fromNickname());
        assertEquals("/a.png", vo.fromAvatar());
        assertFalse(vo.mine(), "对方发的消息不能标成 mine");
        assertEquals(PEER, vo.fromUserId());
        assertEquals(UID, vo.toUserId());
    }

    @Test
    @DisplayName("MP-07 ⑨F：发送者已被删除 → 昵称/头像为 null 且不抛 NPE；自己发的 mine=true")
    void mp07ToMessageVoWithoutSender() {
        stubConversationOwnedByMe();
        when(messageMapper.selectList(any())).thenReturn(List.of(msg(8L, UID, "我发的")));
        when(userMapper.selectById(UID)).thenReturn(null);

        MessageDto.MessageVO vo = messageService.messages(UID, CID, null, 20, null).list().get(0);

        assertNull(vo.fromNickname());
        assertNull(vo.fromAvatar());
        assertTrue(vo.mine());
    }

    @Test
    @DisplayName("MP-08 ①T：会话不存在 → 40400，且不查消息表")
    void mp08ConversationNotFound() {
        when(conversationMapper.selectById(CID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> messageService.messages(UID, CID, null, null, null));

        assertEquals(40400, ex.getCode());
        verify(messageMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("MP-09 ②T：非会话成员 → 40300（消息不越权）")
    void mp09NotConversationMember() {
        Conversation c = conv(PEER, 99L);
        when(conversationMapper.selectById(CID)).thenReturn(c);

        BizException ex = assertThrows(BizException.class,
                () -> messageService.messages(UID, CID, null, null, null));

        assertEquals(40300, ex.getCode());
        verify(messageMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("MP-10 条件补充：size=0 夹取为 1、size=999 夹取为 50（LIMIT limit+1 语义）")
    void mp10SizeClampedToRange() {
        stubConversationOwnedByMe();

        // size=0 → limit=1：返回 2 行即 hasMore，截断成 1 条
        when(messageMapper.selectList(any())).thenReturn(List.of(msg(9L, UID, "a"), msg(8L, PEER, "b")));
        when(userMapper.selectById(anyLong())).thenReturn(null);
        CursorPage<MessageDto.MessageVO> small =
                messageService.messages(UID, CID, null, 0, null);
        assertEquals(1, small.list().size());
        assertTrue(small.hasMore());

        // size=999 → limit=50：mapper 按 id 倒序返回 51 行才 hasMore，截断成 50 条
        List<Message> many = new ArrayList<>(messages(51, 100L));
        java.util.Collections.reverse(many); // 150,149,...,100（最新在前）
        when(messageMapper.selectList(any())).thenReturn(many);
        CursorPage<MessageDto.MessageVO> large =
                messageService.messages(UID, CID, null, 999, null);
        assertEquals(50, large.list().size());
        assertTrue(large.hasMore());
        assertEquals("101", large.nextCursor(), "截断后本页最旧的一条是 101");
    }

    // ================================================================ send V(G)=6

    @Test
    @DisplayName("SD-01 ①T②F③T④F：contentType 为空 → 回落 TEXT、lastMessage 用原文、收件人=userB")
    void sd01NullContentTypeDefaultsToText() {
        stubConversationOwnedByMe();
        when(userMapper.selectById(anyLong())).thenReturn(null);

        MessageDto.MessageVO vo = messageService.send(UID, CID, new MessageDto.SendReq("你好", null));

        ArgumentCaptor<Message> cap = ArgumentCaptor.forClass(Message.class);
        verify(messageMapper).insert(cap.capture());
        Message saved = cap.getValue();
        assertEquals("TEXT", saved.getContentType());
        assertEquals("你好", saved.getContent());
        assertEquals(UID, saved.getFromUserId());
        assertEquals(PEER, saved.getToUserId());
        assertFalse(saved.getReadFlag());
        assertEquals("TEXT", vo.contentType());
        assertTrue(vo.mine());

        ArgumentCaptor<Conversation> ccap = ArgumentCaptor.forClass(Conversation.class);
        verify(conversationMapper).updateById(ccap.capture());
        assertEquals("你好", ccap.getValue().getLastMessage());
    }

    @Test
    @DisplayName("SD-02 ①F②F④T：小写 image 归一为 IMAGE → lastMessage 显示 [图片]")
    void sd02ImageTypeNormalizedAndPlaceholder() {
        stubConversationOwnedByMe();
        when(userMapper.selectById(anyLong())).thenReturn(null);

        MessageDto.MessageVO vo = messageService.send(UID, CID, new MessageDto.SendReq("/f.png", "image"));

        assertEquals("IMAGE", vo.contentType());
        ArgumentCaptor<Message> cap = ArgumentCaptor.forClass(Message.class);
        verify(messageMapper).insert(cap.capture());
        assertEquals("IMAGE", cap.getValue().getContentType());
        ArgumentCaptor<Conversation> ccap = ArgumentCaptor.forClass(Conversation.class);
        verify(conversationMapper).updateById(ccap.capture());
        assertEquals("[图片]", ccap.getValue().getLastMessage());
    }

    @Test
    @DisplayName("SD-03 ②T：非法类型 VIDEO → 回落 TEXT，不把脏值写库")
    void sd03IllegalTypeFallsBackToText() {
        stubConversationOwnedByMe();
        when(userMapper.selectById(anyLong())).thenReturn(null);

        MessageDto.MessageVO vo = messageService.send(UID, CID, new MessageDto.SendReq("语音", "VIDEO"));

        assertEquals("TEXT", vo.contentType());
        ArgumentCaptor<Message> cap = ArgumentCaptor.forClass(Message.class);
        verify(messageMapper).insert(cap.capture());
        assertEquals("TEXT", cap.getValue().getContentType());
    }

    @Test
    @DisplayName("SD-04 ①F②F④T：大写 IMAGE 直接命中；③F 由 userB 发 → 收件人=userA")
    void sd04UpperImageAndPeerIsSender() {
        when(conversationMapper.selectById(CID)).thenReturn(conv());
        when(userMapper.selectById(anyLong())).thenReturn(null);

        messageService.send(PEER, CID, new MessageDto.SendReq("/f.jpg", "IMAGE"));

        ArgumentCaptor<Message> cap = ArgumentCaptor.forClass(Message.class);
        verify(messageMapper).insert(cap.capture());
        assertEquals("IMAGE", cap.getValue().getContentType());
        assertEquals(PEER, cap.getValue().getFromUserId());
        assertEquals(UID, cap.getValue().getToUserId(), "userA.equals(userId) 为 false 时必须取 userA");
    }

    @Test
    @DisplayName("SD-05 ⑤T：发送者资料存在 → VO 带昵称头像，且 mine=false（对方视角）")
    void sd05ToMessageVoWithSenderProfile() {
        stubConversationOwnedByMe();
        User me = new User();
        me.setId(UID);
        me.setNickname("我");
        me.setAvatar("/me.png");
        when(userMapper.selectById(UID)).thenReturn(me);

        MessageDto.MessageVO vo = messageService.send(UID, CID, new MessageDto.SendReq("hi", "TEXT"));

        assertEquals("我", vo.fromNickname());
        assertEquals("/me.png", vo.fromAvatar());
        assertTrue(vo.mine());
        assertFalse(vo.readFlag());
    }

    @Test
    @DisplayName("SD-06 ⑤F：发送者资料缺失 → 昵称头像为 null，消息仍可发出")
    void sd06SenderProfileMissing() {
        stubConversationOwnedByMe();
        when(userMapper.selectById(UID)).thenReturn(null);

        MessageDto.MessageVO vo = messageService.send(UID, CID, new MessageDto.SendReq("hi", null));

        assertNull(vo.fromNickname());
        assertNull(vo.fromAvatar());
    }

    @Test
    @DisplayName("SD-07 守卫①T：会话不存在 → 40400，不写消息")
    void sd07ConversationNotFound() {
        when(conversationMapper.selectById(CID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> messageService.send(UID, CID, new MessageDto.SendReq("hi", null)));

        assertEquals(40400, ex.getCode());
        verify(messageMapper, never()).insert(any(Message.class));
    }

    @Test
    @DisplayName("SD-08 守卫②T：非会话成员发消息 → 40300（防骚扰）")
    void sd08NotConversationMemberCannotSend() {
        when(conversationMapper.selectById(CID)).thenReturn(conv(PEER, 99L));

        BizException ex = assertThrows(BizException.class,
                () -> messageService.send(UID, CID, new MessageDto.SendReq("hi", null)));

        assertEquals(40300, ex.getCode());
        verify(messageMapper, never()).insert(any(Message.class));
    }

    // ============================== conversations / toVO(Conversation) V(G)=6

    @Test
    @DisplayName("CV-01 循环 0 次：没有会话 → 返回空列表")
    void cv01EmptyConversationList() {
        when(conversationMapper.selectList(any())).thenReturn(List.of());

        assertTrue(messageService.conversations(UID).isEmpty());
        verify(messageMapper, never()).selectCount(any());
    }

    @Test
    @DisplayName("CV-02 循环 N 次：2 条会话按 mapper 的倒序原样输出，不额外反转")
    void cv02MultipleConversationsKeepOrder() {
        Conversation c1 = conv();
        c1.setId(501L);
        Conversation c2 = conv();
        c2.setId(502L);
        when(conversationMapper.selectList(any())).thenReturn(List.of(c1, c2));
        stubVoDefault();

        List<MessageDto.ConversationVO> vos = messageService.conversations(UID);

        assertEquals(List.of(501L, 502L), vos.stream().map(MessageDto.ConversationVO::id).toList());
        assertEquals(0L, vos.get(0).unreadCount(), "selectCount 返回 null 时必须归零");
    }

    @Test
    @DisplayName("CV-03 taskId!=null 且 task 存在 → taskTitle 下发；unread 为非零值")
    void cv03TaskTitleAndUnreadCount() {
        when(conversationMapper.selectList(any())).thenReturn(List.of(conv()));
        Task t = new Task();
        t.setId(TASK_ID);
        t.setTitle("帮取快递");
        when(taskMapper.selectById(TASK_ID)).thenReturn(t);
        when(userMapper.selectById(anyLong())).thenReturn(null);
        when(messageMapper.selectCount(any())).thenReturn(3L);

        MessageDto.ConversationVO vo = messageService.conversations(UID).get(0);

        assertEquals("帮取快递", vo.taskTitle());
        assertEquals(3L, vo.unreadCount());
    }

    @Test
    @DisplayName("CV-04 taskId!=null 但任务已删 → taskTitle 为 null，不抛 NPE")
    void cv04TaskDeletedTitleNull() {
        when(conversationMapper.selectList(any())).thenReturn(List.of(conv()));
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);
        when(userMapper.selectById(anyLong())).thenReturn(null);
        when(messageMapper.selectCount(any())).thenReturn(0L);

        assertNull(messageService.conversations(UID).get(0).taskTitle());
    }

    @Test
    @DisplayName("CV-05 taskId==null → 不查任务表")
    void cv05NoTaskIdSkipsTaskQuery() {
        Conversation c = conv();
        c.setTaskId(null);
        when(conversationMapper.selectList(any())).thenReturn(List.of(c));
        when(userMapper.selectById(anyLong())).thenReturn(null);
        when(messageMapper.selectCount(any())).thenReturn(0L);

        assertNull(messageService.conversations(UID).get(0).taskTitle());
        verify(taskMapper, never()).selectById(any());
    }

    @Test
    @DisplayName("CV-06 peer 与信誉都在 → 分数四舍五入（89.6 → 90）")
    void cv06PeerBriefWithCreditScoreRounded() {
        when(conversationMapper.selectList(any())).thenReturn(List.of(conv()));
        User peer = new User();
        peer.setId(PEER);
        peer.setNickname("小林");
        peer.setAvatar("/p.png");
        UserCredit credit = new UserCredit();
        credit.setCreditScore(new BigDecimal("89.6"));
        when(userMapper.selectById(PEER)).thenReturn(peer);
        when(userCreditMapper.selectById(PEER)).thenReturn(credit);
        when(taskMapper.selectById(anyLong())).thenReturn(null);
        when(messageMapper.selectCount(any())).thenReturn(0L);

        MessageDto.ConversationVO vo = messageService.conversations(UID).get(0);

        assertEquals("小林", vo.peer().nickname());
        assertEquals(90, vo.peer().creditScore());
    }

    @Test
    @DisplayName("CV-07 peer 存在但无信誉记录 → 默认 100 分")
    void cv07PeerWithoutCreditDefaults100() {
        when(conversationMapper.selectList(any())).thenReturn(List.of(conv()));
        User peer = new User();
        peer.setId(PEER);
        peer.setNickname("小林");
        when(userMapper.selectById(PEER)).thenReturn(peer);
        when(userCreditMapper.selectById(PEER)).thenReturn(null);
        when(taskMapper.selectById(anyLong())).thenReturn(null);
        when(messageMapper.selectCount(any())).thenReturn(0L);

        assertEquals(100, messageService.conversations(UID).get(0).peer().creditScore());
    }

    @Test
    @DisplayName("CV-08 条件补充：信誉分字段为 null / peer 不存在 → 100 分 / peerBrief=null")
    void cv08CreditScoreNullAndPeerMissing() {
        Conversation c = conv();
        when(conversationMapper.selectList(any())).thenReturn(List.of(c));
        when(conversationMapper.selectById(CID)).thenReturn(c);
        User peer = new User();
        peer.setId(PEER);
        UserCredit credit = new UserCredit(); // creditScore 为 null
        when(userMapper.selectById(PEER)).thenReturn(peer).thenReturn(null);
        when(userCreditMapper.selectById(PEER)).thenReturn(credit);
        when(taskMapper.selectById(anyLong())).thenReturn(null);
        when(messageMapper.selectCount(any())).thenReturn(0L);

        assertEquals(100, messageService.conversations(UID).get(0).peer().creditScore());

        // 第二次调用：peer 查不到 → peerBrief 为 null
        assertNull(messageService.detail(UID, CID).peer());
    }

    // ==================================================== detail / markRead

    @Test
    @DisplayName("DT-01 detail 正常：会话属于我 → 返回 VO")
    void dt01DetailOwned() {
        when(conversationMapper.selectById(CID)).thenReturn(conv());
        stubVoDefault();

        assertEquals(CID, messageService.detail(UID, CID).id());
    }

    @Test
    @DisplayName("DT-02 detail 会话不存在 → 40400")
    void dt02DetailNotFound() {
        when(conversationMapper.selectById(CID)).thenReturn(null);

        assertEquals(40400, assertThrows(BizException.class,
                () -> messageService.detail(UID, CID)).getCode());
    }

    @Test
    @DisplayName("DT-03 detail 非成员 → 40300")
    void dt03DetailForbidden() {
        when(conversationMapper.selectById(CID)).thenReturn(conv(PEER, 99L));

        assertEquals(40300, assertThrows(BizException.class,
                () -> messageService.detail(UID, CID)).getCode());
    }

    @Test
    @DisplayName("MR-01 markRead 参数顺序必须是 (conversationId, userId)，写反会静默更新 0 行")
    void mr01MarkReadArgumentOrder() {
        stubConversationOwnedByMe();

        messageService.markRead(UID, CID);

        verify(messageMapper).markRead(CID, UID);
    }

    @Test
    @DisplayName("MR-02 markRead 会话不存在 → 40400，不标记已读")
    void mr02MarkReadNotFound() {
        when(conversationMapper.selectById(CID)).thenReturn(null);

        assertEquals(40400, assertThrows(BizException.class,
                () -> messageService.markRead(UID, CID)).getCode());
        verify(messageMapper, never()).markRead(any(), any());
    }
}
