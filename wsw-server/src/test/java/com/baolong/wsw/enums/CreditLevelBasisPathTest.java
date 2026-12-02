package com.baolong.wsw.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）。
 *
 * <p>被测对象是 {@link CreditLevel#of(double)}：把 0~120 的信誉分映射成五个等级。
 * 它是「能不能接单」的判定入口，{@code CreditService.syncUserStatus} 和
 * 前端「接单」按钮的可用状态都直接依赖它，属于核心代码。
 *
 * <h3>控制流图</h3>
 * <pre>
 *              ┌──────────────┐
 *              │ score &gt;= 110 ?│──T──▶ EXCELLENT
 *              └──────┬───────┘
 *                     │F
 *              ┌──────▼───────┐
 *              │ score &gt;= 95 ? │──T──▶ GOOD
 *              └──────┬───────┘
 *                     │F
 *              ┌──────▼───────┐
 *              │ score &gt;= 80 ? │──T──▶ NORMAL
 *              └──────┬───────┘
 *                     │F
 *              ┌──────▼───────┐
 *              │ score &gt;= 60 ? │──T──▶ LIMITED
 *              └──────┬───────┘
 *                     │F
 *                     ▼
 *                  FROZEN
 *
 *   判定节点 V = 4，V(G) = V + 1 = 5
 *   基本路径集：P1(①T)  P2(①F②T)  P3(①F②F③T)  P4(①F②F③F④T)  P5(①F②F③F④F)
 * </pre>
 *
 * <h3>取值策略</h3>
 * <p>每条路径取「阈值本身」和「阈值下一档」两个点，等价于在路径覆盖之上补了边界值，
 * 这样既能发现 {@code >=} 写成 {@code >} 的错误，也能发现阈值写反的错误。
 */
@DisplayName("白盒-基本路径：CreditLevel 等级映射")
class CreditLevelBasisPathTest {

    @Test
    @DisplayName("CL-01 路径①T：score ≥ 110 → EXCELLENT")
    void path1Excellent() {
        assertEquals(CreditLevel.EXCELLENT, CreditLevel.of(110), "110 是阈值本身，必须取到 EXCELLENT");
        assertEquals(CreditLevel.EXCELLENT, CreditLevel.of(120), "满分 120 也应落在 EXCELLENT");
        assertEquals(CreditLevel.EXCELLENT, CreditLevel.of(200), "越界高分不应掉档");
    }

    @Test
    @DisplayName("CL-02 路径①F②T：95 ≤ score < 110 → GOOD")
    void path2Good() {
        assertEquals(CreditLevel.GOOD, CreditLevel.of(109.9), "差 0.1 分必须掉到 GOOD");
        assertEquals(CreditLevel.GOOD, CreditLevel.of(95), "95 是阈值本身，必须取到 GOOD");
        assertEquals(CreditLevel.GOOD, CreditLevel.of(102.5));
    }

    @Test
    @DisplayName("CL-03 路径①F②F③T：80 ≤ score < 95 → NORMAL")
    void path3Normal() {
        assertEquals(CreditLevel.NORMAL, CreditLevel.of(94.9));
        assertEquals(CreditLevel.NORMAL, CreditLevel.of(80), "80 是 NORMAL 的下限，仍可接单");
        assertEquals(CreditLevel.NORMAL, CreditLevel.of(87));
    }

    @Test
    @DisplayName("CL-04 路径①F②F③F④T：60 ≤ score < 80 → LIMITED")
    void path4Limited() {
        assertEquals(CreditLevel.LIMITED, CreditLevel.of(79.9), "跌破 80 立即受限");
        assertEquals(CreditLevel.LIMITED, CreditLevel.of(60), "60 是 LIMITED 的下限");
        assertEquals(CreditLevel.LIMITED, CreditLevel.of(70));
    }

    @Test
    @DisplayName("CL-05 路径①F②F③F④F：score < 60 → FROZEN")
    void path5Frozen() {
        assertEquals(CreditLevel.FROZEN, CreditLevel.of(59.9), "差 0.1 分必须冻结");
        assertEquals(CreditLevel.FROZEN, CreditLevel.of(0));
        assertEquals(CreditLevel.FROZEN, CreditLevel.of(-10), "脏数据导致的负分也要落到 FROZEN，不能抛异常");
    }

    @Test
    @DisplayName("CL-06 canAccept：前三个等级可接单，后两个不可")
    void canAcceptOnlyForTopThreeLevels() {
        // canAccept 本身是「or 链」，两条基本路径：命中前三个 → true；落到后两个 → false
        assertTrue(CreditLevel.EXCELLENT.canAccept());
        assertTrue(CreditLevel.GOOD.canAccept());
        assertTrue(CreditLevel.NORMAL.canAccept());
        assertFalse(CreditLevel.LIMITED.canAccept());
        assertFalse(CreditLevel.FROZEN.canAccept());
    }
}
