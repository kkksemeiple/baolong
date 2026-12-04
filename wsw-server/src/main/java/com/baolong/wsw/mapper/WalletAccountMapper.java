package com.baolong.wsw.mapper;

import com.baolong.wsw.entity.WalletAccount;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 钱包账户 Mapper。
 * <p><b>关键</b>：所有余额变动都写成「带条件的原子 UPDATE」，不做「先查后改再写回」。
 * 条件不满足时影响行数为 0，业务层据此判断余额不足 —— 这样即使没有分布式锁，
 * 并发扣款也不会把余额扣成负数。
 */
@Mapper
public interface WalletAccountMapper extends BaseMapper<WalletAccount> {

    /** 按用户取钱包账户（对账/校准用） */
    @Select("SELECT * FROM wallet_account WHERE user_id = #{userId} LIMIT 1")
    WalletAccount selectByUserId(@Param("userId") Long userId);

    /** 可用 → 冻结（发布任务）。要求可用余额足够 */
    @Update("""
            UPDATE wallet_account
               SET available = available - #{amt},
                   frozen    = frozen + #{amt},
                   version   = version + 1,
                   updated_at = NOW()
             WHERE user_id = #{userId}
               AND available >= #{amt}
            """)
    int freeze(@Param("userId") Long userId, @Param("amt") long amt);

    /** 冻结 → 可用（取消/过期退款） */
    @Update("""
            UPDATE wallet_account
               SET frozen    = frozen - #{amt},
                   available = available + #{amt},
                   version   = version + 1,
                   updated_at = NOW()
             WHERE user_id = #{userId}
               AND frozen >= #{amt}
            """)
    int unfreeze(@Param("userId") Long userId, @Param("amt") long amt);

    /** 冻结直接扣除（结算给接单方时，委托方这一侧） */
    @Update("""
            UPDATE wallet_account
               SET frozen    = frozen - #{amt},
                   version   = version + 1,
                   updated_at = NOW()
             WHERE user_id = #{userId}
               AND frozen >= #{amt}
            """)
    int consumeFrozen(@Param("userId") Long userId, @Param("amt") long amt);

    /** 可用余额增加（接单方到账、管理员发币、注册赠送） */
    @Update("""
            UPDATE wallet_account
               SET available = available + #{amt},
                   version   = version + 1,
                   updated_at = NOW()
             WHERE user_id = #{userId}
            """)
    int addAvailable(@Param("userId") Long userId, @Param("amt") long amt);

    /** 欠款增加（违约金不足时记账） */
    @Update("""
            UPDATE wallet_account
               SET debt    = debt + #{amt},
                   version = version + 1,
                   updated_at = NOW()
             WHERE user_id = #{userId}
            """)
    int addDebt(@Param("userId") Long userId, @Param("amt") long amt);

    /** 可用余额扣减（有欠款时优先还款场景） */
    @Update("""
            UPDATE wallet_account
               SET available = available - #{amt},
                   version   = version + 1,
                   updated_at = NOW()
             WHERE user_id = #{userId}
               AND available >= #{amt}
            """)
    int deductAvailable(@Param("userId") Long userId, @Param("amt") long amt);

    /** 欠款减少 */
    @Update("""
            UPDATE wallet_account
               SET debt    = debt - #{amt},
                   version = version + 1,
                   updated_at = NOW()
             WHERE user_id = #{userId}
               AND debt >= #{amt}
            """)
    int reduceDebt(@Param("userId") Long userId, @Param("amt") long amt);

    /**
     * 一次性扣款：可用余额够就全扣，不够则扣光并把差额挂成欠款。
     *
     * <p>为什么必须一条 SQL：以前是先查余额、再 deduct、再 addDebt 三步，
     * 中间被并发花掉时会出现「钱没扣、欠款却记了」或者「扣了、欠款没记」，
     * 恒等式 {@code available - debt = Σ流水} 直接对不上。
     * 放在一条 UPDATE 里，数据库保证读和写在同一个原子操作内完成。
     */
    @Update("""
            UPDATE wallet_account
               SET debt      = debt + (#{amt} - LEAST(available, #{amt})),
                   available = available - LEAST(available, #{amt}),
                   version   = version + 1,
                   updated_at = NOW()
             WHERE user_id = #{userId}
            """)
    int chargeOff(@Param("userId") Long userId, @Param("amt") long amt);

    /**
     * 偿还欠款：可用余额与欠款同额减少。
     * <p>条件同时卡住 available 与 debt，避免并发下只扣余额没减欠款。
     * 调用方用影响行数 0 判断「余额不足」或「欠款已还完」。
     */
    @Update("""
            UPDATE wallet_account
               SET available = available - #{amt},
                   debt      = debt - #{amt},
                   version   = version + 1,
                   updated_at = NOW()
             WHERE user_id = #{userId}
               AND available >= #{amt}
               AND debt >= #{amt}
            """)
    int repayDebt(@Param("userId") Long userId, @Param("amt") long amt);

    /**
     * 给违约金欠款登记补齐期限。
     * <p>已经有更早期限时不覆盖：一次违约还没处理完又违约，按最早的那次算，
     * 不能让新的违约把旧期限往后推。
     */
    @Update("""
            UPDATE wallet_account
               SET debt_due_at = DATE_ADD(NOW(), INTERVAL #{days} DAY),
                   version     = version + 1,
                   updated_at  = NOW()
             WHERE user_id = #{userId}
               AND debt > 0
               AND debt_due_at IS NULL
            """)
    int markDebtDue(@Param("userId") Long userId, @Param("days") int days);

    /** 欠款还清后清掉期限，解除接单/发布限制 */
    @Update("""
            UPDATE wallet_account
               SET debt_due_at = NULL,
                   version     = version + 1,
                   updated_at  = NOW()
             WHERE user_id = #{userId}
               AND debt <= 0
            """)
    int clearDebtDue(@Param("userId") Long userId);

    /**
     * 逾期封禁后清掉期限标记（欠款保留），防止定时任务每分钟重复处理同一个账号。
     */
    @Update("""
            UPDATE wallet_account
               SET debt_due_at = NULL,
                   version     = version + 1,
                   updated_at  = NOW()
             WHERE user_id = #{userId}
               AND debt > 0
            """)
    int clearDebtDueAfterBan(@Param("userId") Long userId);
}
