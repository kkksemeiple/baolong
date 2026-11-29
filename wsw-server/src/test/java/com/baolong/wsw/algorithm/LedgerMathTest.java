package com.baolong.wsw.algorithm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 白盒测试⑤：违约金账务恒等式。
 *
 * <p>覆盖点：
 * <ul>
 *   <li>没有欠款时，退化为原来的「流通 + 冻结 = 发行 − 回收」；</li>
 *   <li>违约人余额不足、产生欠款 D 时，欠款必须在等式右侧（平台应收）；</li>
 *   <li>平台垫付（可扣金额小于发布人份额）的场景；</li>
 *   <li>欠款还清后，等式恢复为无欠款形态；</li>
 *   <li>历史脏数据（欠款多记）必须被判定为不平，证明修复脚本有用。</li>
 * </ul>
 *
 * <p>同时用 {@link #legacyBalanced} 保留旧口径的对照，说明旧公式在欠款场景必然失败。
 */
@DisplayName("白盒-账务：违约金欠款恒等式")
class LedgerMathTest {

    /** 旧口径（错误）：流通 + 冻结 + 欠款 = 发行 − 回收 */
    private static boolean legacyBalanced(long c, long f, long d, long issued, long recycled) {
        return c + f + d == issued - recycled;
    }

    @Test
    @DisplayName("LM-01 无欠款：流通 900 = 发行 1000 − 回收 100")
    void noDebt() {
        assertTrue(LedgerMath.balanced(900, 0, 0, 1000, 100));
    }

    @Test
    @DisplayName("LM-02 含冻结：流通 850 + 冻结 50 = 900")
    void withFrozen() {
        assertTrue(LedgerMath.balanced(850, 50, 0, 1000, 100));
    }

    @Test
    @DisplayName("LM-03 余额不足产生欠款 5：新口径平，旧口径差 10")
    void partialPaymentWithDebt() {
        // 初始 1000；违约金 20，违约人只有 15，发布人拿 10，平台回收 10，欠款 5
        // 流通 = 1000 - 15 + 10 = 995
        assertTrue(LedgerMath.balanced(995, 0, 5, 1000, 10));
        // 旧口径：995 + 0 + 5 = 1000，而 1000 - 10 = 990，差 10 = 2 × 欠款
        assertFalse(legacyBalanced(995, 0, 5, 1000, 10));
    }

    @Test
    @DisplayName("LM-04 平台垫付：可扣 3、发布人拿 10、欠款 17")
    void platformAdvance() {
        // 流通 = 1000 - 3 + 10 = 1007；欠款 = 20 - 3 = 17（7 垫付 + 10 平台份额）
        assertTrue(LedgerMath.balanced(1007, 0, 17, 1000, 10));
        assertFalse(legacyBalanced(1007, 0, 17, 1000, 10));
    }

    @Test
    @DisplayName("LM-05 全额支付：欠款 0，回收 5")
    void fullyPaid() {
        // 违约金 10，违约人够扣，发布人拿 5：流通 = 1000 - 10 + 5 = 995
        assertTrue(LedgerMath.balanced(995, 0, 0, 1000, 5));
    }

    @Test
    @DisplayName("LM-06 欠款还清后恢复无欠款形态")
    void repaid() {
        // LM-03 的欠款 5 还清后：流通再 -5 = 990，欠款 0，回收不变
        assertTrue(LedgerMath.balanced(990, 0, 0, 1000, 10));
    }

    @Test
    @DisplayName("LM-07 历史脏数据（欠款 5 被记成 20）必须判为不平")
    void dirtyDataDetected() {
        // 修复前 user 9 的状态：流通 995、欠款 20、发行 1000、回收 10
        assertFalse(LedgerMath.balanced(995, 0, 20, 1000, 10));
    }
}