package com.baolong.wsw.mapper;

import com.baolong.wsw.entity.BargainRecord;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface BargainRecordMapper extends BaseMapper<BargainRecord> {

    /** 任务被接单 / 取消 / 过期时，把所有待处理报价置为失效 */
    @Update("""
            UPDATE bargain_record
               SET status = 'INVALID', updated_at = NOW()
             WHERE task_id = #{taskId}
               AND status = 'PENDING'
            """)
    int invalidatePending(@Param("taskId") Long taskId);

    /**
     * 同一个人再次报价时，只失效他自己上一条待处理报价。
     * <p>不能像以前那样把任务下所有 PENDING 都失效：那样多个接单人的报价
     * 只会剩下最后一个，发布人看不到完整比价信息。
     */
    @Update("""
            UPDATE bargain_record
               SET status = 'INVALID', updated_at = NOW()
             WHERE task_id = #{taskId}
               AND from_user_id = #{fromUserId}
               AND status = 'PENDING'
            """)
    int invalidatePendingByUser(@Param("taskId") Long taskId,
                                @Param("fromUserId") Long fromUserId);
}
