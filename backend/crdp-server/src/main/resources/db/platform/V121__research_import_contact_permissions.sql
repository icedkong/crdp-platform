INSERT INTO plt_menu(id,parent_id,side,type,module_code,title,perm_code,sort_no,hidden,status) VALUES
(9618,9600,'HOSPITAL','BUTTON','research','导入研究记录','research:import:manage',160,1,'ENABLED'),
(9619,9600,'HOSPITAL','BUTTON','research','查看研究联系记录','research:contact:view',170,1,'ENABLED'),
(9620,9600,'HOSPITAL','BUTTON','research','维护研究联系记录','research:contact:edit',180,1,'ENABLED');
INSERT INTO plt_scope_template(module_code,menu_id) VALUES ('research',9618),('research',9619),('research',9620);
