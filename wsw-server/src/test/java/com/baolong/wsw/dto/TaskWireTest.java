package com.baolong.wsw.dto;

import com.baolong.wsw.enums.ClaimStatus;
import com.baolong.wsw.enums.TaskStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 白盒测试：TaskWire 状态词汇翻译层。
 *
 * <p>被任务域所有出参、查询入参共用：任何一条映射写反，前端就会把「待接单」显示成
 * 「进行中」，或筛选条件查不到数据。用例按 switch 的每个分支 + null 分支覆盖。
 */
@DisplayName("白盒-TaskWire：内外状态词汇映射")
class TaskWireTest {

    @Test
    @DisplayName("WB-WIRE-01 内核→前端：null 原样返回 null")
    void toWireNull() {
        assertNull(TaskWire.toWire((String) null));
        assertNull(TaskWire.toWire((TaskStatus) null));
    }

    @Test
    @DisplayName("WB-WIRE-02 内核→前端：三种重命名状态")
    void toWireRenamed() {
        assertEquals("OPEN", TaskWire.toWire("WAITING"));
        assertEquals("TAKEN", TaskWire.toWire("IN_PROGRESS"));
        assertEquals("SUBMITTED", TaskWire.toWire("TO_CONFIRM"));
        assertEquals("OPEN", TaskWire.toWire(TaskStatus.WAITING));
        assertEquals("TAKEN", TaskWire.toWire(TaskStatus.IN_PROGRESS));
        assertEquals("SUBMITTED", TaskWire.toWire(TaskStatus.TO_CONFIRM));
    }

    @Test
    @DisplayName("WB-WIRE-03 内核→前端：其余状态同名透传（含未知值）")
    void toWirePassThrough() {
        for (String s : new String[]{"COMPLETED", "SETTLED", "DISPUTED", "CANCELLED", "EXPIRED", "UNKNOWN"}) {
            assertEquals(s, TaskWire.toWire(s));
        }
        assertEquals("SETTLED", TaskWire.toWire(TaskStatus.SETTLED));
    }

    @Test
    @DisplayName("WB-WIRE-04 前端→内核：null / 空白 → null")
    void fromWireNullBlank() {
        assertNull(TaskWire.fromWire(null));
        assertNull(TaskWire.fromWire(""));
        assertNull(TaskWire.fromWire("   "));
    }

    @Test
    @DisplayName("WB-WIRE-05 前端→内核：两套词汇都接受，且大小写不敏感")
    void fromWireCompat() {
        assertEquals("WAITING", TaskWire.fromWire("OPEN"));
        assertEquals("WAITING", TaskWire.fromWire("open"));
        assertEquals("WAITING", TaskWire.fromWire("WAITING"));
        assertEquals("IN_PROGRESS", TaskWire.fromWire("TAKEN"));
        assertEquals("IN_PROGRESS", TaskWire.fromWire("IN_PROGRESS"));
        assertEquals("TO_CONFIRM", TaskWire.fromWire("SUBMITTED"));
        assertEquals("TO_CONFIRM", TaskWire.fromWire("TO_CONFIRM"));
    }

    @Test
    @DisplayName("WB-WIRE-06 前端→内核：未知值原样大写（下游查不到即空列表）")
    void fromWireUnknown() {
        assertEquals("WEIRD", TaskWire.fromWire("weird"));
        assertEquals("SETTLED", TaskWire.fromWire("settled"));
    }

    @Test
    @DisplayName("WB-WIRE-07 接单状态：内核→前端（SUBMITTED 视为 ACTIVE）")
    void claimToWire() {
        assertNull(TaskWire.claimToWire((String) null));
        assertNull(TaskWire.claimToWire((ClaimStatus) null));
        assertEquals("ACTIVE", TaskWire.claimToWire("IN_PROGRESS"));
        assertEquals("ACTIVE", TaskWire.claimToWire("SUBMITTED"));
        assertEquals("FINISHED", TaskWire.claimToWire("COMPLETED"));
        assertEquals("CANCELLED", TaskWire.claimToWire("CANCELLED"));
        assertEquals("ACTIVE", TaskWire.claimToWire(ClaimStatus.SUBMITTED));
    }

    @Test
    @DisplayName("WB-WIRE-08 接单状态：前端→内核（大小写不敏感 + 未知值透传）")
    void claimFromWire() {
        assertNull(TaskWire.claimFromWire(null));
        assertEquals("IN_PROGRESS", TaskWire.claimFromWire("ACTIVE"));
        assertEquals("IN_PROGRESS", TaskWire.claimFromWire("active"));
        assertEquals("IN_PROGRESS", TaskWire.claimFromWire("IN_PROGRESS"));
        assertEquals("COMPLETED", TaskWire.claimFromWire("FINISHED"));
        assertEquals("COMPLETED", TaskWire.claimFromWire("completed"));
        assertEquals("COMPLETED", TaskWire.claimFromWire("COMPLETED"));
        assertEquals("OTHER", TaskWire.claimFromWire("other"));
    }
}