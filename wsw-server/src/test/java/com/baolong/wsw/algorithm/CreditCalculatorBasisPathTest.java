package com.baolong.wsw.algorithm;

import com.baolong.wsw.enums.CreditLevel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）——信誉评分主干。
 *
 * <h3>一、控制流图</h3>
 * <pre>
 *   ① n == 0 ? ─────────────T──────────▶ rawFinish = 0.90（先验）
 *        │F
 *        └──▶ rawFinish = finished / n
 *                     │
 *   ② finished == 0 ? ───T──────────────▶ rawOnTime = 0.90（先验）
 *        │F
 *        └──▶ rawOnTime = onTime / finished
 *                     │
 *   ③ n == 0 ? ─────────────T──────────▶ rawDispute = 0.05（先验）
 *        │F
 *        └──▶ rawDispute = dispute / n
 *                     │
 *   ④ n == 0 ? ─────────────T──────────▶ rawCancel = 0.05（先验）
 *        │F
 *        └──▶ rawCancel = cancel / n
 *                     │
 *   ⑤ reviewAvg &lt;= 0 ? ────T──────────▶ rawReview = 4.5（先验）
 *        │F
 *        └──▶ rawReview = reviewAvg
 *                     │
 *   ⑥ n &gt;= 20 ? ───────────T──────────▶ alpha = 1
 *        │F
 *   ⑦ n &gt; 5 ? ────────────T──────────▶ alpha = (n-5)/15
 *        │F
 *        └──▶ alpha = 0
 *                     │
 *                     ▼
 *            五项加权 → 归一 → 映射等级
 * </pre>
 *
 * <h3>二、环形复杂度：为什么取 6 条而不是 8 条</h3>
 * <p>按图上的判定节点数直接算：V = 7，V(G) = V + 1 = <b>8</b>；
 * 用边点公式 E − N + 2 验算同样是 8。
 *
 * <p>但 ①③④ 是<b>同一个条件</b>（{@code n == 0}）在代码里写了三遍：它没有副作用、
 * 三次求值结果必然相同，所以「①取真、③取假」这类路径要求 {@code n} 同时为 0 与不为 0，
 * 是<b>不可行路径</b>。把这三个等价判定合并成一个节点后，判定数降为 5，得
 * V(G) = 5 + 1 = <b>6</b>，这 6 条全部可行——基本路径集取这 6 条。
 * 答辩若被问「为什么不是 8」，答案就是这个：8 是形式上界，含 2 条不可行路径。
 *
 * <h3>三、基本路径集（合并等价判定后）</h3>
 * <pre>
 *   BP-01  ①T ②T ⑤T ⑥F ⑦F   n=0 且无评价
 *   BP-02  ①T ②T ⑤F ⑥F ⑦F   n=0 但有评价（先验仍然覆盖真实评价）
 *   BP-03  ①F ②T ⑤F ⑥F ⑦T   n=6 且一单未完成（准时率回落到先验）
 *   BP-04  ①F ②F ⑤F ⑥F ⑦T   n=6 且全部完成
 *   BP-05  ①F ②F ⑤F ⑥T            n=20 满样本
 *   BP-06  ①F ②T ⑤T ⑥T            n=20 但一单未完成、无评价
 * </pre>
 *
 * <p>六条路径合起来覆盖了全部 10 条分支边（每个判定的真、假各一次），满足基本路径覆盖。
 * 断言里同时校验「中间比率」和「总分」，因为只看总分无法判断走的是哪条分支——
 * 例如 BP-03 与 BP-04 的分差只有 2.6 分，但完成率一个是 0.84、一个是 0.9067。
 */
@DisplayName("白盒-基本路径：CreditCalculator 信誉评分主干")
class CreditCalculatorBasisPathTest {

    private static final double DELTA = 1e-9;

    private static CreditCalculator.Result run(int total, int finished, int onTime,
                                               int dispute, int cancel, double review) {
        return CreditCalculator.compute(
                new CreditCalculator.Metrics(total, finished, onTime, dispute, cancel, review));
    }

    @Test
    @DisplayName("BP-01 ①T②T⑤T⑥F⑦F：零单、无评价，全部取先验，109.2 分")
    void bp01ZeroSampleWithoutReview() {
        CreditCalculator.Result r = run(0, 0, 0, 0, 0, 0);

        assertEquals(0.90, r.finishRate(), DELTA, "零单时完成率必须回落先验 0.90");
        assertEquals(0.90, r.onTimeRate(), DELTA);
        assertEquals(0.05, r.disputeRate(), DELTA);
        assertEquals(0.05, r.cancelRate(), DELTA);
        assertEquals(4.50, r.reviewScore(), DELTA, "无评价（0 分）必须回落到先验 4.5");
        assertEquals(109.2, r.score(), DELTA);
        assertEquals(CreditLevel.GOOD, r.level());
    }

    @Test
    @DisplayName("BP-02 ①T②T⑤F⑥F⑦F：零单但填了 4.0 分评价，先验仍然覆盖真实值")
    void bp02ZeroSampleIgnoresRealReview() {
        CreditCalculator.Result r = run(0, 0, 0, 0, 0, 4.0);

        // 走了 ⑤F（rawReview = 4.0），但 alpha = 0，混合后仍是先验 4.5
        assertEquals(4.50, r.reviewScore(), DELTA, "零单时真实评价被 alpha=0 完全稀释");
        assertEquals(109.2, r.score(), DELTA, "与 BP-01 同分，证明 alpha=0 时真实数据不参与");
    }

    @Test
    @DisplayName("BP-03 ①F②T⑤F⑥F⑦T：6 单全未完成，准时率回落先验，107.3 分")
    void bp03SixClaimsNoneFinished() {
        CreditCalculator.Result r = run(6, 0, 0, 0, 0, 5.0);

        // alpha = (6-5)/15 = 1/15，真实值占 1/15，先验占 14/15
        assertEquals(0.84, r.finishRate(), DELTA, "0.0 与 0.90 按 1:14 混合 = 0.84");
        assertEquals(0.90, r.onTimeRate(), DELTA, "一单未完成时准时率无法计算，回落先验");
        assertEquals(4.53, r.reviewScore(), DELTA, "5.0 与 4.5 混合 = 4.5333");
        assertEquals(107.3, r.score(), DELTA);
    }

    @Test
    @DisplayName("BP-04 ①F②F⑤F⑥F⑦T：6 单全部按时完成，109.9 分")
    void bp04SixClaimsAllFinished() {
        CreditCalculator.Result r = run(6, 6, 6, 0, 0, 5.0);

        assertEquals(0.9067, r.finishRate(), DELTA);
        assertEquals(0.9067, r.onTimeRate(), DELTA, "有完成单时才走 ②F，用真实准时率");
        assertEquals(109.9, r.score(), DELTA, "比 BP-03 高 2.6 分，差距来自完成率与准时率");
    }

    @Test
    @DisplayName("BP-05 ①F②F⑤F⑥T：满 20 单且全优，alpha=1，满分 120")
    void bp05FullSamplePerfect() {
        CreditCalculator.Result r = run(20, 20, 20, 0, 0, 5.0);

        assertEquals(1.0, r.finishRate(), DELTA, "满样本后完全采用真实数据");
        assertEquals(1.0, r.onTimeRate(), DELTA);
        assertEquals(120.0, r.score(), DELTA);
        assertEquals(CreditLevel.EXCELLENT, r.level());
    }

    @Test
    @DisplayName("BP-06 ①F②T⑤T⑥T：20 单全未完成且无评价，78.0 分掉到 LIMITED")
    void bp06FullSampleAllFailed() {
        CreditCalculator.Result r = run(20, 0, 0, 0, 0, 0);

        assertEquals(0.0, r.finishRate(), DELTA, "满样本且一单未完成，完成率就是 0");
        assertEquals(0.90, r.onTimeRate(), DELTA, "②T：无完成单，准时率仍是先验 0.90");
        assertEquals(4.50, r.reviewScore(), DELTA, "⑤T：无评价，仍是先验 4.5");
        // 0.30×0 + 0.25×0.9 + 0.25×0.9 + 0.10×1 + 0.10×1 = 0.65 → 78.0
        assertEquals(78.0, r.score(), DELTA);
        assertEquals(CreditLevel.LIMITED, r.level(), "78 分跌破 80，接单权限被收回");
        assertFalse(r.level().canAccept());
    }

    @Test
    @DisplayName("补充：样本足够但无评价，只掉 3 分（⑤T 在 alpha=1 下的影响）")
    void reviewPriorStillCostsThreePointsAtFullSample() {
        CreditCalculator.Result r = run(20, 20, 20, 0, 0, 0);

        // 0.30 + 0.25 + 0.25×0.9 + 0.10 + 0.10 = 0.975 → 117.0
        assertEquals(117.0, r.score(), DELTA);
        assertEquals(CreditLevel.EXCELLENT, r.level());
    }
}
