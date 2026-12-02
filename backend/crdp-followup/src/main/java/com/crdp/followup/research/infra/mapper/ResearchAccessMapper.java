package com.crdp.followup.research.infra.mapper;

import com.crdp.followup.research.domain.ResearchMemberView;
import com.crdp.followup.research.domain.ResearchProjectView;
import com.crdp.framework.datascope.IgnoreScope;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 项目目录和成员元数据查询均在 SQL 内限定操作者关系，不读取患者或入组数据。 */
@Mapper
public interface ResearchAccessMapper {
    String ACCESS =
            " FROM rs_project p JOIN rs_project_member mine ON mine.project_id=p.id AND mine.user_id=#{actor} JOIN rs_project_member leadrow ON leadrow.lead_slot=p.id ";
    String FIELDS = "SELECT p.id,p.code,p.name,leadrow.user_id AS leadUserId,p.version ";
    String SEARCH = " WHERE LOCATE(#{keyword},p.name)>0 OR LOCATE(#{keyword},p.code)>0 ";
    String METADATA = "仅项目元数据，SQL 限定当前用户的项目成员关系，不涉及患者范围";
    String ROSTER = "仅项目成员名册，SQL 限定当前用户为本项目负责人，不涉及患者范围";
    String MEMBERS =
            " FROM rs_project_member m JOIN rs_project_member owner ON owner.lead_slot=m.project_id AND owner.user_id=#{actor} JOIN sys_user u ON u.id=m.user_id WHERE m.project_id=#{project} ";

    @IgnoreScope(reason = METADATA)
    @Select(FIELDS + ACCESS + SEARCH + " ORDER BY p.id DESC LIMIT #{limit} OFFSET #{offset}")
    List<ResearchProjectView> list(long actor, String keyword, long offset, int limit);

    @IgnoreScope(reason = METADATA)
    @Select("SELECT COUNT(*)" + ACCESS + SEARCH)
    long count(long actor, String keyword);

    @IgnoreScope(reason = METADATA)
    @Select(FIELDS + ACCESS + " WHERE p.id=#{project}")
    ResearchProjectView detail(long actor, long project);

    @IgnoreScope(reason = ROSTER)
    @Select(FIELDS + ACCESS + " WHERE p.id=#{project} AND mine.member_role='LEAD' FOR UPDATE")
    ResearchProjectView lockLedProject(long actor, long project);

    @IgnoreScope(reason = ROSTER)
    @Select(
            "SELECT m.user_id AS userId,u.display_name AS displayName,m.member_role AS role"
                    + MEMBERS
                    + " ORDER BY m.member_role,m.user_id LIMIT #{limit} OFFSET #{offset}")
    List<ResearchMemberView> members(long actor, long project, long offset, int limit);

    @IgnoreScope(reason = ROSTER)
    @Select("SELECT COUNT(*)" + MEMBERS)
    long memberCount(long actor, long project);

    @Insert(
            "INSERT INTO rs_project_member(project_id,user_id,member_role) VALUES(#{project},#{user},'MEMBER')")
    void add(long project, long user);

    @Delete(
            "DELETE FROM rs_project_member WHERE project_id=#{project} AND user_id=#{user} AND member_role='MEMBER'")
    int remove(long project, long user);

    @Update("UPDATE rs_project SET version=version+1 WHERE id=#{project}")
    void advanceVersion(long project);
}
