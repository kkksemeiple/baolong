package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import com.baolong.wsw.dto.ForumDto;
import com.baolong.wsw.entity.Favorite;
import com.baolong.wsw.entity.Post;
import com.baolong.wsw.entity.PostLike;
import com.baolong.wsw.entity.PostReply;
import com.baolong.wsw.entity.User;
import com.baolong.wsw.enums.AuthStatus;
import com.baolong.wsw.enums.UserRole;
import com.baolong.wsw.mapper.BrowseHistoryMapper;
import com.baolong.wsw.mapper.FavoriteMapper;
import com.baolong.wsw.mapper.PostLikeMapper;
import com.baolong.wsw.mapper.PostMapper;
import com.baolong.wsw.mapper.PostReplyMapper;
import com.baolong.wsw.mapper.UserCreditMapper;
import com.baolong.wsw.mapper.UserMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：分支 / 条件覆盖 —— ForumService（论坛：发帖 / 回帖 / 点赞 / 收藏 / 删除）。
 *
 * <p>重点覆盖的判定与复合条件：
 * <ul>
 *   <li>{@code create}：实名条件 {@code author == null || !APPROVED}；敏感词 {@code hitWord != null}</li>
 *   <li>{@code reply}：父回复存在性 {@code parent == null || !postId.equals || !NORMAL}；
 *       通知去重的两个复合条件（被回复人 / 楼主）</li>
 *   <li>{@code delete}：权限 {@code requireOwnerOrAdmin} 的 {@code currentUserId==null}、
 *       {@code ownerId.equals}、{@code (user!=null && ADMIN) || (user!=null && SADMIN)}</li>
 *   <li>{@code like/favorite}：{@code DuplicateKeyException} 兜底；{@code unlike}：{@code deleted > 0}</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-分支覆盖：ForumService 论坛")
class ForumServiceBranchTest {

    private static final Long USER_ID = 1L;
    private static final Long OTHER_ID = 2L;
    private static final Long POST_ID = 100L;

    @Mock
    private PostMapper postMapper;
    @Mock
    private PostReplyMapper replyMapper;
    @Mock
    private PostLikeMapper likeMapper;
    @Mock
    private FavoriteMapper favoriteMapper;
    @Mock
    private BrowseHistoryMapper browseHistoryMapper;
    @Mock
    private UserMapper userMapper;
    @Mock
    private UserCreditMapper userCreditMapper;
    @Mock
    private AuditService auditService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private WalletService walletService;

    @InjectMocks
    private ForumService forumService;

    // ------------------------------------------------------------------ 工具

    private User user(Long id, String authStatus, String role) {
        User u = new User();
        u.setId(id);
        u.setUsername("u" + id);
        u.setNickname("昵称" + id);
        u.setAuthStatus(authStatus);
        u.setRole(role);
        return u;
    }

    private Post post(Long authorId) {
        Post p = new Post();
        p.setId(POST_ID);
        p.setTitle("标题");
        p.setContent("正文");
        p.setAuthorId(authorId);
        p.setStatus("NORMAL");
        p.setReplyCount(0);
        p.setLikeCount(0);
        return p;
    }

    /** create 正常路径所需的 detail() 链路打桩 */
    private void stubCreateDetailChain(User author, Post created) {
        when(userMapper.selectById(USER_ID)).thenReturn(author);
        doAnswer(inv -> {
            Post p = inv.getArgument(0);
            p.setId(POST_ID);
            return 1;
        }).when(postMapper).insert(any(Post.class));
        when(postMapper.selectById(POST_ID)).thenReturn(created);
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(author));
        when(userCreditMapper.selectBatchIds(anyCollection())).thenReturn(List.of());
        when(likeMapper.selectList(any())).thenReturn(List.of());
        when(favoriteMapper.selectList(any())).thenReturn(List.of());
    }

    // ------------------------------------------------------------------ create

    @Test
    @DisplayName("FC-01 条件 author==null 取 true：作者不存在，拒绝发帖")
    void createRejectsMissingAuthor() {
        when(userMapper.selectById(USER_ID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () ->
                forumService.create(USER_ID, new ForumDto.CreatePostReq("标题", "正文", null)));

        assertTrue(ex.getMessage().contains("实名认证"));
        verify(postMapper, never()).insert(any(Post.class));
    }

    @Test
    @DisplayName("FC-02 条件 author!=null 且 !APPROVED：未实名，拒绝发帖")
    void createRejectsUnauthenticatedAuthor() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, AuthStatus.PENDING.name(), null));

        BizException ex = assertThrows(BizException.class, () ->
                forumService.create(USER_ID, new ForumDto.CreatePostReq("标题", "正文", null)));

        assertTrue(ex.getMessage().contains("实名认证"));
        verify(postMapper, never()).insert(any(Post.class));
    }

    @Test
    @DisplayName("FC-03 条件 hitWord!=null 取 true：命中敏感词，先发后审入队")
    void createEnqueuesSensitivePost() {
        stubCreateDetailChain(user(USER_ID, AuthStatus.APPROVED.name(), null), post(USER_ID));

        forumService.create(USER_ID, new ForumDto.CreatePostReq("代考服务", "正文", null));

        verify(postMapper).insert(any(Post.class));
        verify(auditService).enqueue(eq("POST"), anyLong(), anyString(), anyString(), eq(USER_ID), anyString());
    }

    @Test
    @DisplayName("FC-04 条件 hitWord==null 取 false：无敏感词，不入队")
    void createSkipsAuditForCleanPost() {
        stubCreateDetailChain(user(USER_ID, AuthStatus.APPROVED.name(), null), post(USER_ID));

        forumService.create(USER_ID, new ForumDto.CreatePostReq("正常标题", "正常正文", null));

        verify(postMapper).insert(any(Post.class));
        verify(auditService, never()).enqueue(anyString(), anyLong(), anyString(), anyString(), anyLong(), anyString());
    }

    // ------------------------------------------------------------------ reply

    @Test
    @DisplayName("FR-01 父回复 parent==null：楼中楼指向不存在楼层，拒绝")
    void replyRejectsMissingParent() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));
        when(replyMapper.selectById(9L)).thenReturn(null);

        assertThrows(BizException.class, () ->
                forumService.reply(USER_ID, POST_ID, new ForumDto.CreateReplyReq("内容", 9L)));
    }

    @Test
    @DisplayName("FR-02 父回复 postId 不匹配：跨帖引用，拒绝")
    void replyRejectsParentFromOtherPost() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));
        PostReply parent = new PostReply();
        parent.setId(9L);
        parent.setPostId(999L);
        parent.setStatus("NORMAL");
        parent.setAuthorId(OTHER_ID);
        when(replyMapper.selectById(9L)).thenReturn(parent);

        assertThrows(BizException.class, () ->
                forumService.reply(USER_ID, POST_ID, new ForumDto.CreateReplyReq("内容", 9L)));
    }

    @Test
    @DisplayName("FR-03 父回复 status!=NORMAL：已删除楼层，拒绝")
    void replyRejectsDeletedParent() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));
        PostReply parent = new PostReply();
        parent.setId(9L);
        parent.setPostId(POST_ID);
        parent.setStatus("DELETED");
        parent.setAuthorId(OTHER_ID);
        when(replyMapper.selectById(9L)).thenReturn(parent);

        assertThrows(BizException.class, () ->
                forumService.reply(USER_ID, POST_ID, new ForumDto.CreateReplyReq("内容", 9L)));
    }

    @Test
    @DisplayName("FR-04 顶层回复（parentId==null）且楼主回复自己：不发任何通知")
    void replyTopLevelByAuthorSendsNoNotification() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, AuthStatus.APPROVED.name(), null));

        forumService.reply(USER_ID, POST_ID, new ForumDto.CreateReplyReq("正常回复", null));

        verify(replyMapper).insert(any(PostReply.class));
        verify(postMapper).incrReply(POST_ID, 1);
        verify(notificationService, never()).push(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("FR-05 回帖命中敏感词：入审核队列（先发后审）")
    void replyEnqueuesSensitiveContent() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, AuthStatus.APPROVED.name(), null));

        forumService.reply(USER_ID, POST_ID, new ForumDto.CreateReplyReq("代考包过", null));

        verify(replyMapper).insert(any(PostReply.class));
        verify(auditService).enqueue(eq("REPLY"), any(), anyString(), anyString(), eq(USER_ID), anyString());
    }

    @Test
    @DisplayName("FR-06 楼中楼且回复他人：通知被回复人，且不重复通知楼主")
    void replyNestedNotifiesParentAuthorOnly() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));
        PostReply parent = new PostReply();
        parent.setId(9L);
        parent.setPostId(POST_ID);
        parent.setStatus("NORMAL");
        parent.setAuthorId(OTHER_ID);
        when(replyMapper.selectById(9L)).thenReturn(parent);
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, AuthStatus.APPROVED.name(), null));

        forumService.reply(USER_ID, POST_ID, new ForumDto.CreateReplyReq("回复你", 9L));

        // 只通知被回复人 OTHER_ID，不重复通知楼主（楼主就是自己）
        verify(notificationService).push(eq(OTHER_ID), any(), any(), any(), any(), any());
        verify(notificationService, never()).push(eq(USER_ID), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("FR-07 顶层回复他人帖子：通知楼主（parent==null 分支）")
    void replyTopLevelNotifiesPostAuthor() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(OTHER_ID));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, AuthStatus.APPROVED.name(), null));

        forumService.reply(USER_ID, POST_ID, new ForumDto.CreateReplyReq("顶一下", null));

        verify(notificationService).push(eq(OTHER_ID), any(), any(), any(), any(), any());
    }

    // ------------------------------------------------------------------ deleteReply

    @Test
    @DisplayName("FD-01 回帖不存在：reply==null，拒绝")
    void deleteReplyRejectsMissingReply() {
        when(replyMapper.selectById(9L)).thenReturn(null);

        assertThrows(BizException.class, () -> forumService.deleteReply(USER_ID, 9L));
    }

    @Test
    @DisplayName("FD-02 回帖已删除：status!=NORMAL，拒绝")
    void deleteReplyRejectsNonNormalReply() {
        PostReply reply = new PostReply();
        reply.setId(9L);
        reply.setPostId(POST_ID);
        reply.setStatus("DELETED");
        reply.setAuthorId(USER_ID);
        when(replyMapper.selectById(9L)).thenReturn(reply);

        assertThrows(BizException.class, () -> forumService.deleteReply(USER_ID, 9L));
    }

    @Test
    @DisplayName("FD-03 正常删除：置 DELETED 并回帖数 -1")
    void deleteReplySucceeds() {
        PostReply reply = new PostReply();
        reply.setId(9L);
        reply.setPostId(POST_ID);
        reply.setStatus("NORMAL");
        reply.setAuthorId(USER_ID);
        when(replyMapper.selectById(9L)).thenReturn(reply);

        forumService.deleteReply(USER_ID, 9L);

        verify(replyMapper).updateById(any(PostReply.class));
        verify(postMapper).incrReply(POST_ID, -1);
    }

    // ------------------------------------------------------------------ like / unlike / favorite

    @Test
    @DisplayName("FL-01 重复点赞：DuplicateKeyException 兜底为 conflict")
    void likeRejectsDuplicate() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));
        doThrow(new DuplicateKeyException("dup")).when(likeMapper).insert(any(PostLike.class));

        assertThrows(BizException.class, () -> forumService.like(USER_ID, POST_ID));
    }

    @Test
    @DisplayName("FL-02 正常点赞：插入记录并点赞数 +1")
    void likeSucceeds() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));

        forumService.like(USER_ID, POST_ID);

        verify(likeMapper).insert(any(PostLike.class));
        verify(postMapper).incrLike(POST_ID, 1);
    }

    @Test
    @DisplayName("FU-01 取消点赞 deleted>0：点赞数 -1")
    void unlikeDecrementsWhenExisted() {
        when(likeMapper.delete(any())).thenReturn(1);

        forumService.unlike(USER_ID, POST_ID);

        verify(postMapper).incrLike(POST_ID, -1);
    }

    @Test
    @DisplayName("FU-02 取消点赞 deleted==0：不扣点赞数")
    void unlikeSkipsWhenAbsent() {
        when(likeMapper.delete(any())).thenReturn(0);

        forumService.unlike(USER_ID, POST_ID);

        verify(postMapper, never()).incrLike(anyLong(), anyInt());
    }

    @Test
    @DisplayName("FF-01 重复收藏：DuplicateKeyException 兜底为 conflict")
    void favoriteRejectsDuplicate() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));
        doThrow(new DuplicateKeyException("dup")).when(favoriteMapper).insert(any(Favorite.class));

        assertThrows(BizException.class, () -> forumService.favorite(USER_ID, POST_ID));
    }

    @Test
    @DisplayName("FF-02 正常收藏：插入收藏记录")
    void favoriteSucceeds() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));

        forumService.favorite(USER_ID, POST_ID);

        verify(favoriteMapper).insert(any(Favorite.class));
    }

    // ------------------------------------------------------------------ delete（权限复合条件）

    @Test
    @DisplayName("DL-01 currentUserId==null：未登录，拒绝（unauthorized）")
    void deleteRejectsNullCurrentUser() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(OTHER_ID));

        assertThrows(BizException.class, () -> forumService.delete(null, POST_ID));
    }

    @Test
    @DisplayName("DL-02 非作者且非管理员：forbidden")
    void deleteRejectsStranger() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(OTHER_ID));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, null, UserRole.USER.name()));

        assertThrows(BizException.class, () -> forumService.delete(USER_ID, POST_ID));
    }

    @Test
    @DisplayName("DL-03 作者本人：ownerId.equals 分支，正常删除")
    void deleteByOwnerSucceeds() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(USER_ID));

        forumService.delete(USER_ID, POST_ID);

        verify(postMapper).updateById(any(Post.class));
    }

    @Test
    @DisplayName("DL-04 管理员：条件 (user!=null && ADMIN) 取 true，正常删除")
    void deleteByAdminSucceeds() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(OTHER_ID));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, null, UserRole.ADMIN.name()));

        forumService.delete(USER_ID, POST_ID);

        verify(postMapper).updateById(any(Post.class));
    }

    @Test
    @DisplayName("DL-05 超级管理员：条件 (user!=null && SADMIN) 取 true，正常删除")
    void deleteBySuperAdminSucceeds() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(OTHER_ID));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, null, UserRole.SADMIN.name()));

        forumService.delete(USER_ID, POST_ID);

        verify(postMapper).updateById(any(Post.class));
    }
}
