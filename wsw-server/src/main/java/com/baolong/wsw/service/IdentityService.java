package com.baolong.wsw.service;

import com.baolong.wsw.entity.IdentityBlacklist;
import com.baolong.wsw.entity.User;
import com.baolong.wsw.mapper.IdentityBlacklistMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 实名身份黑名单。
 * <p>只按学号判定（姓名重名太常见，不能单独作为封禁依据）。
 * 学号是实名认证时提交的，且认证通过后不允许重复挂在别的账号上，
 * 所以它足以代表「同一个人」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdentityService {

    private final IdentityBlacklistMapper blacklistMapper;

    /** 该实名身份是否已被永久封禁 */
    public boolean isBlacklisted(String studentNo) {
        if (studentNo == null || studentNo.isBlank()) {
            return false;
        }
        Long count = blacklistMapper.selectCount(
                Wrappers.<IdentityBlacklist>lambdaQuery()
                        .eq(IdentityBlacklist::getStudentNo, studentNo.trim()));
        return count != null && count > 0;
    }

    /**
     * 把用户写入实名黑名单（幂等：同一学号只留一条）。
     * <p>用户没有学号时退回用「用户名」占位，至少能挡住同账号复活。
     */
    public void blacklist(User user, String reason) {
        if (user == null) {
            return;
        }
        String studentNo = user.getStudentNo();
        String key = (studentNo == null || studentNo.isBlank())
                ? "USER:" + user.getId() : studentNo.trim();
        Long exists = blacklistMapper.selectCount(
                Wrappers.<IdentityBlacklist>lambdaQuery()
                        .eq(IdentityBlacklist::getStudentNo, key));
        if (exists != null && exists > 0) {
            return;
        }
        IdentityBlacklist item = new IdentityBlacklist();
        item.setStudentNo(key);
        item.setRealName(user.getRealName());
        item.setUserId(user.getId());
        item.setReason(reason);
        item.setCreatedAt(LocalDateTime.now());
        try {
            blacklistMapper.insert(item);
        } catch (Exception e) {
            log.warn("写入实名黑名单失败: userId={}, key={}", user.getId(), key, e);
        }
    }
}