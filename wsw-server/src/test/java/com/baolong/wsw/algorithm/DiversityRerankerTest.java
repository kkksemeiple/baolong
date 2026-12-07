package com.baolong.wsw.algorithm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 白盒测试：多样性重排。
 *
 * <p>重点验证“前 20 条同发布者 ≤2、同类型 ≤4”的硬约束，
 * 以及被挤出约束窗口的条目必须按原顺序追加、不能丢任务。
 */
@DisplayName("白盒-推荐算法：DiversityReranker 多样性重排")
class DiversityRerankerTest {

    private record Item(long publisher, String type, int seq) {
    }

    @Test
    @DisplayName("供给充足时前 20 条满足发布者≤2、类型≤4")
    void topWindowRespectsCaps() {
        // 10 个发布者、6 个类型、40 条候选：足够填满 20 条
        List<Item> sorted = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            sorted.add(new Item(i % 10, "T" + (i % 6), i));
        }

        List<Item> result = DiversityReranker.rerank(
                sorted, Item::publisher, Item::type);

        assertEquals(40, result.size(), "重排不能丢任务");
        Map<Long, Integer> publisherCount = new HashMap<>();
        Map<String, Integer> typeCount = new HashMap<>();
        for (Item item : result.subList(0, 20)) {
            publisherCount.merge(item.publisher(), 1, Integer::sum);
            typeCount.merge(item.type(), 1, Integer::sum);
        }
        publisherCount.values().forEach(c ->
                assertTrue(c <= DiversityReranker.MAX_PER_PUBLISHER,
                        "前20条同一发布者超过上限：" + publisherCount));
        typeCount.values().forEach(c ->
                assertTrue(c <= DiversityReranker.MAX_PER_TYPE,
                        "前20条同一类型超过上限：" + typeCount));
    }

    @Test
    @DisplayName("被约束挤下的条目按原顺序追加，不丢失")
    void deferredItemsKeepOrderAndAreNotDropped() {
        // 同一个发布者 25 条：前 20 条窗口最多只能放 2 条
        List<Item> sorted = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            sorted.add(new Item(7L, "T" + (i % 6), i));
        }

        List<Item> result = DiversityReranker.rerank(
                sorted, Item::publisher, Item::type);

        assertEquals(25, result.size());
        assertEquals(0, result.get(0).seq());
        assertEquals(1, result.get(1).seq());
        // 其余条目保持原始顺序接在后面
        for (int i = 2; i < 25; i++) {
            assertEquals(i, result.get(i).seq());
        }
    }

    @Test
    @DisplayName("前20条填满后，被挤下的高分条目排在剩余低分条目之前")
    void deferredHighScoreComesBeforeRemainingTail() {
        List<Item> sorted = new ArrayList<>();
        // 分数最高的 5 条都来自发布者 7：前两条进窗口，后三条被多样性挤下
        for (int i = 0; i < 5; i++) {
            sorted.add(new Item(7L, "A" + i, i));
        }
        // 后面 20 条来自不同发布者/不同虚构类型，足以填满窗口，并留下 seq 23、24 两条尾巴
        for (int i = 0; i < 20; i++) {
            sorted.add(new Item(100L + i, "B" + i, 5 + i));
        }

        List<Item> result = DiversityReranker.rerank(
                sorted, Item::publisher, Item::type);

        assertEquals(25, result.size(), "重排不能丢任务");
        // 前 20 条：seq 0、1 + seq 5~22
        assertEquals(0, result.get(0).seq());
        assertEquals(1, result.get(1).seq());
        assertEquals(5, result.get(2).seq());
        assertEquals(22, result.get(19).seq());
        // 被挤下的高分 seq 2、3、4 应排在第 21~23 位，而不是列表末尾
        assertEquals(2, result.get(20).seq());
        assertEquals(3, result.get(21).seq());
        assertEquals(4, result.get(22).seq());
        // 最后才是未处理的低分尾巴 seq 23、24
        assertEquals(23, result.get(23).seq());
        assertEquals(24, result.get(24).seq());
    }

    @Test
    @DisplayName("单条或空列表原样返回")
    void edgeCases() {
        assertEquals(0, DiversityReranker.rerank(
                new ArrayList<Item>(), Item::publisher, Item::type).size());
        List<Item> one = List.of(new Item(1L, "PICKUP", 0));
        assertEquals(one, DiversityReranker.rerank(
                one, Item::publisher, Item::type));
    }
}
