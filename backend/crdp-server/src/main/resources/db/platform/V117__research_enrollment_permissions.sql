INSERT INTO plt_menu(id,parent_id,side,type,module_code,title,perm_code,sort_no,hidden,status) VALUES
(9606,9600,'HOSPITAL','BUTTON','research','查看研究入组','research:enrollment:view',60,1,'ENABLED'),
(9607,9600,'HOSPITAL','BUTTON','research','研究入组','research:enrollment:create',70,1,'ENABLED'),
(9608,9600,'HOSPITAL','BUTTON','research','退出研究','research:enrollment:exit',80,1,'ENABLED');
INSERT INTO plt_scope_template(module_code,menu_id) VALUES ('research',9606),('research',9607),('research',9608);
