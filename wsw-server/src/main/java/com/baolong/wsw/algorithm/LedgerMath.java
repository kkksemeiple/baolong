package com.baolong.wsw.algorithm;

/**
 * 屋币账务恒等式（纯函数，便于单测）。
 *
 * <p><b>为什么欠款在等式右边</b>：{@code debt} 是「平台应收」，不是用户钱包里的钱。
 * 罚金发生时，违约人可能只扣得动一部分，差额挂成欠款；这部分钱并没有留在用户体系里，
 * 只是平台还没收到。所以它必须从「流通 + 冻结」里排除，而不是加进去。
 *
 * <pre>
 *   流通 + 冻结 = 发行 − 回收 + 欠款
 * </pre>
 *
 * <p>等价写法：{@code 流通 + 冻结 − 欠款 = 发行 − 回收}。
 *
 * <p><b>旧口径错在哪</b>：以前写成 {@code 流通 + 冻结 + 欠款 = 发行 − 回收}，
 * 等于把应收当成货币；同时「回收」又按罚金全额记了平台那一半（未收到的部分也在里面）。
 * 同一笔欠款 D 被两头各算错一次，所以每发生一笔余额不足的违约，两边就会相差 {@code 2D}。
 */
public final class LedgerMath {

    private LedgerMath() {
    }

    /**
     * 账务恒等式是否成立。
     *
     * @param circulating 当前流通量（所有账户 available 之和）
     * @param frozen      冻结量（所有账户 frozen 之和）
     * @param debt        欠款总额（平台应收）
     * @param issued      累计发行（GRANT + 正向冲正）
     * @param recycled    累计回收（罚金中归平台的部分 + 负向冲正）
     */
    public static boolean balanced(long circulating, long frozen, long debt, long issued, long recycled) {
        return circulating + frozen == issued - recycled + debt;
    }
}