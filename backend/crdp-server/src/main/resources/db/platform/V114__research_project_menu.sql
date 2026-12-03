-- RS-03：模块由 ModuleRegistry 登记；医院通过既有模块开通流程显式获得授权。
INSERT INTO plt_menu
(id,parent_id,side,type,module_code,title,route_name,path,component,perm_code,sort_no,hidden,status)
VALUES
(9600,0,'HOSPITAL','MENU','research','科研项目','ResearchProjects','/research/projects','research/projects/index','research:project:view',45,0,'ENABLED'),
(9601,9600,'HOSPITAL','BUTTON','research','新建项目',NULL,NULL,NULL,'research:project:create',10,1,'ENABLED');

INSERT INTO plt_scope_template (module_code,menu_id)
VALUES ('research',9600),('research',9601);
