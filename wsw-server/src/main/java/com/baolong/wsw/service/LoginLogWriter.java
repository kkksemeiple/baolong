package com.baolong.wsw.service;

import com.baolong.wsw.entity.LoginLog;
import com.baolong.wsw.mapper.LoginLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 登录日志写入器。
 *
 * <p>登录失败时 {@code AuthService.login()} 会抛异常回滚事务，如果日志写在同一个事务里
 * 会被一起回滚，导致失败记录永远落不了库。这里用 {@code REQUIRES_NEW} 开独立事务：
 * 先提交日志，再让外层登录事务回滚。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LoginLogWriter {

    private final LoginLogMapper loginLogMapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void write(Long userId, boolean success, String ip, String device, String msg) {
        LoginLog entry = new LoginLog();
        entry.setUserId(userId);
        entry.setIp(ip);
        entry.setDevice(device);
        entry.setSuccess(success);
        entry.setMsg(msg);
        entry.setCreatedAt(LocalDateTime.now());
        loginLogMapper.insert(entry);
    }
}
