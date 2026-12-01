package com.richard.fyoung.bom.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.bom.domain.entity.BomTaskDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BomTaskMapper extends BaseMapper<BomTaskDO> {

    /**
     * FOR UPDATE SKIP LOCKED 领取一个可执行任务。
     * <p>Worker 是系统级调度，领取时还不知道任务属于哪个租户，故跳过租户行级过滤（系统级治理任务）；
     * 领取之后的读写必须在 {@code TenantContext.runWith(task.getTenantId(), ...)} 内进行。</p>
     * @return 领取到的任务，或 null
     */
    @InterceptorIgnore(tenantLine = "1")
    BomTaskDO pollAndLock(@Param("workerId") String workerId,
                          @Param("perJobLlmLimit") int perJobLlmLimit);

    /**
     * 回收僵死任务：RUNNING 且 locked_at 超过超时阈值的任务重置为 QUEUED。
     * @return 回收数量
     */
    @InterceptorIgnore(tenantLine = "1")
    int recoverStaleTasks(@Param("timeoutMinutes") int timeoutMinutes);
}