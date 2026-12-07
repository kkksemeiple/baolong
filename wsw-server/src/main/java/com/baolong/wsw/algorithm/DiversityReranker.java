package com.baolong.wsw.algorithm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 多样性重排器（DiversityReranker）。
 * <p>打分会把高分的挑上来，但结果可能是一屏全是同一个人发的小任务，
 * 或者连续十条全是「代取」——这就是刷屏。这里在打分排序之后做一次约束重排：
 * <ul>
 *   <li>前 20 条内，同一发布者最多 2 条</li>
 *   <li>前 20 条内，同一类型最多 4 条</li>
 * </ul>
 * 被挤下来的条目不会丢：先按原顺序接在前 20 条之后，再追加其余未处理条目。
 *
 * <p>类型上限取 4 而不是 3 的原因：系统一共只有六类任务，若上限为 3，
 * 6×3=18 &lt; 20，前 20 条在数学上不可能填满；取 4 后 6×4=24 ≥ 20，
 * 既保留“单类型不能霸屏”，又保证推荐列表能排满。
 */
public final class DiversityReranker {

    /** 约束窗口：只对前 20 条生效 */
    public static final int WINDOW = 20;
    public static final int MAX_PER_PUBLISHER = 2;
    public static final int MAX_PER_TYPE = 4;

    private DiversityReranker() {
    }

    /**
     * @param sorted       已按分数降序排列的列表
     * @param publisherOf  取发布者 ID
     * @param typeOf       取任务类型
     */
    public static <T> List<T> rerank(List<T> sorted,
                                     Function<T, Long> publisherOf,
                                     Function<T, String> typeOf) {
        if (sorted == null || sorted.size() <= 1) {
            return sorted == null ? List.of() : sorted;
        }
        List<T> result = new ArrayList<>(sorted.size());
        List<T> deferred = new ArrayList<>();
        Map<Long, Integer> publisherCount = new HashMap<>();
        Map<String, Integer> typeCount = new HashMap<>();

        int i = 0;
        for (; i < sorted.size() && result.size() < WINDOW; i++) {
            T item = sorted.get(i);
            Long publisher = publisherOf.apply(item);
            String type = typeOf.apply(item);

            boolean publisherFull = publisherCount.getOrDefault(publisher, 0) >= MAX_PER_PUBLISHER;
            boolean typeFull = typeCount.getOrDefault(type, 0) >= MAX_PER_TYPE;
            if (publisherFull || typeFull) {
                deferred.add(item);
                continue;
            }
            result.add(item);
            publisherCount.merge(publisher, 1, Integer::sum);
            typeCount.merge(type, 1, Integer::sum);
        }
        // 前 20 条填满后，被约束挤下来的条目仍保持原分数顺序，接着排在前 20 条后面，
        // 然后才是尚未检查的剩余条目。不能把 deferred 全部挪到整个列表末尾，
        // 否则高分但被多样性挤下的任务会排到低分任务后面。
        result.addAll(deferred);
        result.addAll(sorted.subList(i, sorted.size()));
        return result;
    }
}
