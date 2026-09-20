package com.tds.dos.dal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tds.dos.dal.entity.TbPrivacyOrchestration;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 多方隐私编排工单 Mapper
 */
@Mapper
public interface TbPrivacyOrchestrationMapper extends BaseMapper<TbPrivacyOrchestration> {

    @Select("SELECT * FROM tb_privacy_orchestration WHERE contract_id = #{contractId} AND f_delete_mark = 0 LIMIT 1")
    TbPrivacyOrchestration selectByContractId(@Param("contractId") String contractId);

    @Update("UPDATE tb_privacy_orchestration SET status = #{status}, f_update_time = NOW() WHERE id = #{id} AND f_delete_mark = 0")
    int updateStatus(@Param("id") String id, @Param("status") Integer status);
}
