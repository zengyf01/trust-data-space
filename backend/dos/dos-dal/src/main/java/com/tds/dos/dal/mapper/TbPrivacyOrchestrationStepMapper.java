package com.tds.dos.dal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationStep;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 编排步骤 Mapper
 */
@Mapper
public interface TbPrivacyOrchestrationStepMapper extends BaseMapper<TbPrivacyOrchestrationStep> {

    @Select("SELECT * FROM tb_privacy_orchestration_step WHERE orchestration_id = #{orchestrationId} AND f_delete_mark = 0 ORDER BY sequence ASC, f_create_time ASC")
    List<TbPrivacyOrchestrationStep> selectByOrchestrationId(@Param("orchestrationId") String orchestrationId);

    @Select("SELECT * FROM tb_privacy_orchestration_step WHERE orchestration_id = #{orchestrationId} AND step_code = #{stepCode} AND f_delete_mark = 0 LIMIT 1")
    TbPrivacyOrchestrationStep selectByStepCode(@Param("orchestrationId") String orchestrationId, @Param("stepCode") String stepCode);

    @Update("UPDATE tb_privacy_orchestration_step SET status = #{status}, f_update_time = NOW() WHERE id = #{id} AND f_delete_mark = 0")
    int updateStatus(@Param("id") String id, @Param("status") Integer status);

    @Update("UPDATE tb_privacy_orchestration_step SET task_id = #{taskId}, status = 2, started_at = NOW(), f_update_time = NOW() WHERE id = #{id} AND f_delete_mark = 0")
    int markRunning(@Param("id") String id, @Param("taskId") String taskId);

    @Update("UPDATE tb_privacy_orchestration_step SET result = #{result}, status = 3, finished_at = NOW(), f_update_time = NOW() WHERE id = #{id} AND f_delete_mark = 0")
    int markSuccess(@Param("id") String id, @Param("result") String result);

    @Update("UPDATE tb_privacy_orchestration_step SET status = 4, execution_log = #{errorMsg}, finished_at = NOW(), f_update_time = NOW() WHERE id = #{id} AND f_delete_mark = 0")
    int markFailed(@Param("id") String id, @Param("errorMsg") String errorMsg);

    @Delete("DELETE FROM tb_privacy_orchestration_step WHERE orchestration_id = #{orchestrationId}")
    int deleteByOrchestrationId(@Param("orchestrationId") String orchestrationId);
}
