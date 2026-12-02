-- RS-04：操作权限由院内角色分配，执行时另行核验本项目负责人关系。
INSERT INTO plt_menu
(id,parent_id,side,type,module_code,title,perm_code,sort_no,hidden,status)
VALUES (9602,9600,'HOSPITAL','BUTTON','research','维护项目成员','research:member:manage',20,1,'ENABLED');

INSERT INTO plt_scope_template (module_code,menu_id) VALUES ('research',9602);
