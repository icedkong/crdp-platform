INSERT INTO plt_menu(id,parent_id,side,type,module_code,title,perm_code,sort_no,hidden,status) VALUES
(9612,9600,'HOSPITAL','BUTTON','research','查看研究随访记录','research:record:view',100,1,'ENABLED'),
(9613,9600,'HOSPITAL','BUTTON','research','录入研究随访记录','research:record:edit',110,1,'ENABLED'),
(9614,9600,'HOSPITAL','BUTTON','research','新增研究临时任务','research:task:create',120,1,'ENABLED');
INSERT INTO plt_scope_template(module_code,menu_id) VALUES ('research',9612),('research',9613),('research',9614);
