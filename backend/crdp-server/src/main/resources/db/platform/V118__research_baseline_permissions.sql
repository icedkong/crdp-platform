INSERT INTO plt_menu(id,parent_id,side,type,module_code,title,route_name,path,component,perm_code,sort_no,hidden,status) VALUES
(9609,9600,'HOSPITAL','MENU','research','研究基线','ResearchBaselineEdit','/research/patients/:id/enrollments/:enrollmentId/baseline','followup/patient/baseline-edit','research:baseline:view',90,1,'ENABLED'),
(9610,9609,'HOSPITAL','BUTTON','research','编辑研究基线',NULL,NULL,NULL,'research:baseline:edit',10,1,'ENABLED'),
(9611,9609,'HOSPITAL','BUTTON','research','锁定或解锁研究基线',NULL,NULL,NULL,'research:baseline:lock',20,1,'ENABLED');
INSERT INTO plt_scope_template(module_code,menu_id) VALUES ('research',9609),('research',9610),('research',9611);
