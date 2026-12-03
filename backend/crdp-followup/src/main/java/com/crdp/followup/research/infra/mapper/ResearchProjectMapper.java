package com.crdp.followup.research.infra.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ResearchProjectMapper {
    @Select("SELECT id FROM sys_user WHERE id = #{id} AND status = 'ENABLED' FOR SHARE")
    Long lockEnabledUser(long id);

    @Insert("INSERT INTO rs_project(code,name,created_by) VALUES (#{code},#{name},#{creator})")
    void insertProject(
            @Param("code") String code, @Param("name") String name, @Param("creator") long creator);

    /** 仅在同一事务连接上读取刚插入的自增键。 */
    @Select("SELECT LAST_INSERT_ID()")
    long insertedId();

    @Insert(
            "INSERT INTO rs_project_member(project_id,user_id,member_role) VALUES (#{project},#{user},'LEAD')")
    void insertLead(@Param("project") long project, @Param("user") long user);
}
