INSERT INTO plt_menu
(id,parent_id,side,type,module_code,title,perm_code,sort_no,hidden,status) VALUES
(9603,9600,'HOSPITAL','BUTTON','research','查看研究方案','research:protocol:view',30,1,'ENABLED'),
(9604,9600,'HOSPITAL','BUTTON','research','编辑研究方案','research:protocol:edit',40,1,'ENABLED'),
(9605,9600,'HOSPITAL','BUTTON','research','发布研究方案','research:protocol:publish',50,1,'ENABLED');
INSERT INTO plt_scope_template(module_code,menu_id) VALUES ('research',9603),('research',9604),('research',9605);
