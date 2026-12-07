package com.baolong.wsw.algorithm;

import com.baolong.wsw.enums.TaskType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 白盒测试：TaskTypeMeta 六类任务元数据。
 *
 * <p>任务域所有「类型差异」都来自这张注册表（是否要地点、是否要凭证、是否独占、
 * 接单资格），业务代码里没有 if(type==...)。用例覆盖：注册表完整性、OTHER 兜底、
 * 六类关键属性的组合、注册表不可变。
 */
@DisplayName("白盒-TaskTypeMeta：六类任务元数据")
class TaskTypeMetaTest {

    @Test
    @DisplayName("WB-META-01 注册表覆盖全部 6 种任务类型，且 key 与 meta.type 一致")
    void registryComplete() {
        Map<TaskType, TaskTypeMeta> all = TaskTypeMeta.all();
        assertEquals(6, all.size());
        for (TaskType type : TaskType.values()) {
            assertTrue(all.containsKey(type), "缺少类型：" + type);
            assertEquals(type, all.get(type).type());
        }
    }

    @Test
    @DisplayName("WB-META-02 未知/null 类型回退到 OTHER（而不是 NPE）")
    void unknownFallback() {
        assertEquals(TaskType.OTHER, TaskTypeMeta.of(null).type());
    }

    @Test
    @DisplayName("WB-META-03 OTHER：不限时间、不要求地点/凭证、允许邻接")
    void otherMeta() {
        TaskTypeMeta meta = TaskTypeMeta.of(TaskType.OTHER);
        assertEquals(TaskTypeMeta.TimeMode.FLEXIBLE, meta.timeMode());
        assertFalse(meta.needLocation());
        assertFalse(meta.needProof());
        assertTrue(meta.allowBargain());
        assertEquals(TaskTypeMeta.OverlapPolicy.ALLOW_NEIGHBOR, meta.overlapPolicy());
        assertEquals(TaskTypeMeta.Qualification.NONE, meta.qualification());
    }

    @Test
    @DisplayName("WB-META-04 PICKUP/BUY/MOVE：单点时间、需地点/凭证、必须独占")
    void pointTypes() {
        for (TaskType type : new TaskType[]{TaskType.PICKUP, TaskType.BUY, TaskType.MOVE}) {
            TaskTypeMeta meta = TaskTypeMeta.of(type);
            assertEquals(TaskTypeMeta.TimeMode.POINT, meta.timeMode(), type + " timeMode");
            assertTrue(meta.needLocation(), type + " needLocation");
            assertTrue(meta.needProof(), type + " needProof");
            assertEquals(TaskTypeMeta.OverlapPolicy.EXCLUSIVE, meta.overlapPolicy(), type + " overlap");
            assertEquals(TaskTypeMeta.Qualification.NONE, meta.qualification(), type + " qualification");
        }
    }

    @Test
    @DisplayName("WB-META-05 RENT/TUTOR：时间段、需实名（REALNAME）")
    void realnameTypes() {
        for (TaskType type : new TaskType[]{TaskType.RENT, TaskType.TUTOR}) {
            TaskTypeMeta meta = TaskTypeMeta.of(type);
            assertEquals(TaskTypeMeta.TimeMode.RANGE, meta.timeMode(), type + " timeMode");
            assertEquals(TaskTypeMeta.Qualification.REALNAME, meta.qualification(), type + " qualification");
            assertTrue(meta.needLocation(), type + " needLocation");
            assertTrue(meta.needProof(), type + " needProof");
        }
    }

    @Test
    @DisplayName("WB-META-06 注册表不可变（防止运行时被业务代码篡改）")
    void registryImmutable() {
        Map<TaskType, TaskTypeMeta> all = TaskTypeMeta.all();
        assertThrows(UnsupportedOperationException.class,
                () -> all.put(TaskType.OTHER, all.get(TaskType.OTHER)));
    }
}