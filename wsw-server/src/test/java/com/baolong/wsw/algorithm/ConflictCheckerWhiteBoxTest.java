package com.baolong.wsw.algorithm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 白盒测试补充：ConflictChecker 的两级判定（BLOCK / WARN / NONE）。
 *
 * <p>覆盖 check() 的每条分支：入参空、时间窗缺失、时间重叠 + 独占/非独占、
 * 边界相接不算重叠、地点邻近（≤2h）WARN、同地点但间隔过大 NONE、
 * 列表中存在非法记录时跳过继续判定。现有 {@code ConflictCheckerTest} 覆盖基础场景，
 * 本类补充边界与组合分支。
 */
@DisplayName("白盒-ConflictChecker：BLOCK/WARN/NONE 分支覆盖")
class ConflictCheckerWhiteBoxTest {

    private static final LocalDateTime T10 = LocalDateTime.of(2026, 12, 10, 10, 0);
    private static final LocalDateTime T11 = LocalDateTime.of(2026, 12, 10, 11, 0);

    private static ConflictChecker.Candidate candidate(LocalDateTime start, LocalDateTime end,
                                                       String location, boolean exclusive) {
        return new ConflictChecker.Candidate(start, end, location, exclusive);
    }

    private static ConflictChecker.Occupied occupied(long id, LocalDateTime start, LocalDateTime end,
                                                     String location) {
        return new ConflictChecker.Occupied(id, "既有任务" + id, start, end, location);
    }

    @Test
    @DisplayName("WB-CF-01 null 候选 / null 或空已占用列表 → NONE")
    void emptyInputs() {
        assertEquals(ConflictChecker.Level.NONE,
                ConflictChecker.check(null, List.of()).level());
        assertEquals(ConflictChecker.Level.NONE,
                ConflictChecker.check(candidate(T10, T11, "A", true), null).level());
        assertEquals(ConflictChecker.Level.NONE,
                ConflictChecker.check(candidate(T10, T11, "A", true), List.of()).level());
    }

    @Test
    @DisplayName("WB-CF-02 候选时间窗缺失 → NONE（不做时间冲突判定）")
    void candidateWithoutWindow() {
        ConflictChecker.Occupied occ = occupied(1, T10, T11, "A");
        assertEquals(ConflictChecker.Level.NONE,
                ConflictChecker.check(candidate(null, T11, "A", true), List.of(occ)).level());
        assertEquals(ConflictChecker.Level.NONE,
                ConflictChecker.check(candidate(T10, null, "A", true), List.of(occ)).level());
    }

    @Test
    @DisplayName("WB-CF-03 独占任务时间重叠 → BLOCK，带冲突任务 id 与提示")
    void exclusiveOverlapBlocks() {
        ConflictChecker.Result r = ConflictChecker.check(
                candidate(T10, T11, "A", true),
                List.of(occupied(7, T10.plusMinutes(30), T11.plusHours(1), "B")));
        assertEquals(ConflictChecker.Level.BLOCK, r.level());
        assertTrue(r.blocked());
        assertEquals(7L, r.taskId());
        assertTrue(r.message().contains("既有任务7"));
    }

    @Test
    @DisplayName("WB-CF-04 非独占任务时间重叠 → WARN，允许接单")
    void nonExclusiveOverlapWarns() {
        ConflictChecker.Result r = ConflictChecker.check(
                candidate(T10, T11, "A", false),
                List.of(occupied(8, T10.plusMinutes(30), T11.plusHours(1), "B")));
        assertEquals(ConflictChecker.Level.WARN, r.level());
        assertFalse(r.blocked());
        assertEquals(8L, r.taskId());
    }

    @Test
    @DisplayName("WB-CF-05 时间边界相接（end == start）不算重叠；地点不同 → NONE")
    void touchingBoundaryIsNotOverlap() {
        ConflictChecker.Result r = ConflictChecker.check(
                candidate(T10, T11, "A", true),
                List.of(occupied(9, T10.minusHours(1), T10, "B")));
        assertEquals(ConflictChecker.Level.NONE, r.level());
        assertNull(r.taskId());
    }

    @Test
    @DisplayName("WB-CF-06 同地点且间隔 ≤2 小时 → WARN")
    void neighborhoodWarns() {
        // 既有 08:00-09:00，候选 10:00-11:00：间隔 1h，地点相同
        ConflictChecker.Result r = ConflictChecker.check(
                candidate(T10, T11, "图书馆", true),
                List.of(occupied(10, T10.minusHours(2), T10.minusHours(1), "图书馆")));
        assertEquals(ConflictChecker.Level.WARN, r.level());
        assertTrue(r.message().contains("同一地点"));
    }

    @Test
    @DisplayName("WB-CF-07 同地点但间隔 >2 小时 → NONE")
    void neighborhoodTooFar() {
        ConflictChecker.Result r = ConflictChecker.check(
                candidate(T10.plusHours(2), T11.plusHours(2), "图书馆", true),
                List.of(occupied(11, T10.minusHours(2), T10.minusHours(1), "图书馆")));
        assertEquals(ConflictChecker.Level.NONE, r.level());
    }

    @Test
    @DisplayName("WB-CF-08 地点不同且时间不重叠 → NONE")
    void differentLocationNoConflict() {
        ConflictChecker.Result r = ConflictChecker.check(
                candidate(T10, T11, "A", true),
                List.of(occupied(12, T10.minusHours(3), T10.minusHours(2), "B")));
        assertEquals(ConflictChecker.Level.NONE, r.level());
    }

    @Test
    @DisplayName("WB-CF-09 列表含时间缺失的脏记录：跳过它，继续判定后续重叠 → BLOCK")
    void skipDirtyRecordThenBlock() {
        ConflictChecker.Occupied dirty = occupied(13, null, null, "A");
        ConflictChecker.Occupied overlap = occupied(14, T10.plusMinutes(30), T11, "B");
        ConflictChecker.Result r = ConflictChecker.check(
                candidate(T10, T11, "A", true), List.of(dirty, overlap));
        assertEquals(ConflictChecker.Level.BLOCK, r.level());
        assertEquals(14L, r.taskId());
    }
}