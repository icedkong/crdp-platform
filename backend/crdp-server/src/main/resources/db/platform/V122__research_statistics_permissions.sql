INSERT INTO plt_menu(id,parent_id,side,type,module_code,title,perm_code,sort_no,hidden,status) VALUES
(9621,9600,'HOSPITAL','BUTTON','research','查看研究统计','research:stats:view',190,1,'ENABLED'),
(9622,9600,'HOSPITAL','BUTTON','research','导出研究统计','research:stats:export',200,1,'ENABLED'),
(9623,9600,'HOSPITAL','BUTTON','research','审批研究导出','research:export:approve',210,1,'ENABLED');
INSERT INTO plt_scope_template(module_code,menu_id) VALUES ('research',9621),('research',9622),('research',9623);
