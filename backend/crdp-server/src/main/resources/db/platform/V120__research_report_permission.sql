INSERT INTO plt_menu(id,parent_id,side,type,module_code,title,perm_code,sort_no,hidden,status) VALUES
(9615,9600,'HOSPITAL','BUTTON','research','查看研究报告','research:report:view',130,1,'ENABLED'),
(9616,9600,'HOSPITAL','BUTTON','research','归档研究报告','research:report:upload',140,1,'ENABLED'),
(9617,9600,'HOSPITAL','BUTTON','research','映射研究报告','research:report:map',150,1,'ENABLED');
INSERT INTO plt_scope_template(module_code,menu_id) VALUES ('research',9615),('research',9616),('research',9617);
