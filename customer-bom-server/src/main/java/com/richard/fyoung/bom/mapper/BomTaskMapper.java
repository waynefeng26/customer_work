package com.richard.fyoung.bom.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.bom.domain.entity.BomTaskDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BomTaskMapper extends BaseMapper<BomTaskDO> {

    /**
     * FOR UPDATE SKIP LOCKED 领取一个可执行任务。
     * @return 领取到的任务，或 null
     */
    BomTaskDO pollAndLock(@Param("workerId") String workerId,
                          @Param("perJobLlmLimit") int perJobLlmLimit);

    /**
     * 回收僵死任务：RUNNING 且 locked_at 超过超时阈值的任务重置为 QUEUED。
     * @return 回收数量
     */
    int recoverStaleTasks(@Param("timeoutMinutes") int timeoutMinutes);
}