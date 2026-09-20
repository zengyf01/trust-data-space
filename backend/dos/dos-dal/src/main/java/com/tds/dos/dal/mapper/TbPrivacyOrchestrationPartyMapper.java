package com.tds.dos.dal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationParty;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 编排参与方 Mapper
 */
@Mapper
public interface TbPrivacyOrchestrationPartyMapper extends BaseMapper<TbPrivacyOrchestrationParty> {

    @Select("SELECT * FROM tb_privacy_orchestration_party WHERE orchestration_id = #{orchestrationId} AND f_delete_mark = 0 ORDER BY f_create_time ASC")
    List<TbPrivacyOrchestrationParty> selectByOrchestrationId(@Param("orchestrationId") String orchestrationId);
}
