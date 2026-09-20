package com.tds.dos.dal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tds.dos.dal.entity.TbPrivacyTemplate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 编排模板 Mapper
 */
@Mapper
public interface TbPrivacyTemplateMapper extends BaseMapper<TbPrivacyTemplate> {

    @Select("SELECT * FROM tb_privacy_template WHERE template_code = #{templateCode} AND f_delete_mark = 0 LIMIT 1")
    TbPrivacyTemplate selectByCode(@Param("templateCode") String templateCode);

    @Select("SELECT * FROM tb_privacy_template WHERE f_delete_mark = 0 ORDER BY template_type ASC, template_code ASC")
    List<TbPrivacyTemplate> listAll();
}
