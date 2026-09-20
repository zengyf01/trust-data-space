package com.tds.dos.dal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationEdge;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 编排边 Mapper
 */
@Mapper
public interface TbPrivacyOrchestrationEdgeMapper extends BaseMapper<TbPrivacyOrchestrationEdge> {

    @Select("SELECT * FROM tb_privacy_orchestration_edge WHERE orchestration_id = #{orchestrationId} AND f_delete_mark = 0 ORDER BY f_create_time ASC")
    List<TbPrivacyOrchestrationEdge> selectByOrchestrationId(@Param("orchestrationId") String orchestrationId);

    @Delete("DELETE FROM tb_privacy_orchestration_edge WHERE orchestration_id = #{orchestrationId}")
    int deleteByOrchestrationId(@Param("orchestrationId") String orchestrationId);
}
