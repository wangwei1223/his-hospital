-- =====================================================================
-- V2 基础数据：默认机构、编号规则、系统参数、标准值域、权限菜单、内置角色
-- =====================================================================

-- 默认机构（安装后由系统管理员修改为实际医院信息）
INSERT INTO org_institution (id, code, name, name_en, short_name, grade, hosp_type, ownership)
VALUES (1, 'H0001', '本院', 'Hospital', '本院', '二级', '综合', '民营');

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('PATIENT_NO', '',    0, 10, '病历号'),
 ('STAFF_CODE', 'EMP', 0, 6,  '工号'),
 ('DEPT_CODE',  'D',   0, 4,  '科室编码');

-- ---------- 系统参数 ----------
INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('security.password.minLength',     '8',     'INT',  'SECURITY', '密码最小长度', 'Minimum password length'),
 ('security.password.expireDays',    '90',    'INT',  'SECURITY', '密码有效期（天）', 'Password expiry (days)'),
 ('security.password.historyCount',  '3',     'INT',  'SECURITY', '不得与最近几次密码相同', 'Password history count'),
 ('security.login.maxFailCount',     '5',     'INT',  'SECURITY', '连续登录失败锁定次数', 'Failed logins before lockout'),
 ('security.login.lockMinutes',      '30',    'INT',  'SECURITY', '锁定时长（分钟）', 'Lockout duration (minutes)'),
 ('security.session.timeoutMinutes', '30',    'INT',  'SECURITY', '会话超时（分钟）', 'Session timeout (minutes)'),
 ('security.session.singleLogin',    'false', 'BOOL', 'SECURITY', '同一账号只允许一处登录', 'Single session per account'),
 ('system.defaultLocale',            'zh-CN', 'STRING','SYSTEM',  '默认界面语言', 'Default interface language');

-- ---------- 标准值域 ----------
INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('GENDER',           '性别',         'Sex',                   'GB/T 2261.1-2003', 0, 1),
 ('ID_TYPE',          '身份证件类别', 'ID Document Type',      'WS 364.3 CV02.01.101', 0, 2),
 ('MARITAL',          '婚姻状况',     'Marital Status',        'GB/T 2261.2-2003', 0, 3),
 ('ETHNICITY',        '民族',         'Ethnicity',             'GB/T 3304-1991', 0, 4),
 ('NATIONALITY',      '国籍',         'Nationality',           'GB/T 2659', 1, 5),
 ('OCCUPATION',       '职业',         'Occupation',            'GB/T 2261.4', 1, 6),
 ('CONTACT_RELATION', '联系人关系',   'Relationship',          'GB/T 4761-2008', 0, 7),
 ('ABO',              'ABO 血型',     'ABO Blood Group',       'WS 364.3 CV04.50.005', 0, 8),
 ('TITLE',            '专业技术职务', 'Professional Title',    'GB/T 8561（参考）', 1, 9),
 ('INSURANCE_TYPE',   '医保类型',     'Insurance Type',        '国家医保险种类型（参考）', 1, 10);

-- 说明：dict_item.id 使用 1..9999 的固定值，应用生成的雪花 ID 远大于此，不会冲突
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (101,'GENDER','0','未知的性别','Unknown',1),(102,'GENDER','1','男','Male',2),(103,'GENDER','2','女','Female',3),(104,'GENDER','9','未说明的性别','Unspecified',4),
 (201,'ID_TYPE','01','居民身份证','Resident ID Card',1),(202,'ID_TYPE','02','居民户口簿','Household Register',2),(203,'ID_TYPE','03','护照','Passport',3),
 (204,'ID_TYPE','04','军官证','Military Officer ID',4),(205,'ID_TYPE','05','驾驶证','Driving License',5),
 (206,'ID_TYPE','06','港澳居民来往内地通行证','Mainland Travel Permit for HK/Macao Residents',6),
 (207,'ID_TYPE','07','台湾居民来往大陆通行证','Mainland Travel Permit for Taiwan Residents',7),(208,'ID_TYPE','99','其他法定有效证件','Other Valid ID',8),
 (301,'MARITAL','10','未婚','Unmarried',1),(302,'MARITAL','20','已婚','Married',2),(303,'MARITAL','30','丧偶','Widowed',3),(304,'MARITAL','40','离婚','Divorced',4),(305,'MARITAL','90','未说明','Unspecified',5),
 (601,'OCCUPATION','11','国家公务员','Civil Servant',1),(602,'OCCUPATION','13','专业技术人员','Professional',2),(603,'OCCUPATION','17','职员','Clerk',3),
 (604,'OCCUPATION','21','企业管理人员','Manager',4),(605,'OCCUPATION','24','工人','Worker',5),(606,'OCCUPATION','27','农民','Farmer',6),(607,'OCCUPATION','31','学生','Student',7),
 (608,'OCCUPATION','37','现役军人','Military',8),(609,'OCCUPATION','51','自由职业者','Freelancer',9),(610,'OCCUPATION','54','个体经营者','Self-employed',10),
 (611,'OCCUPATION','70','无业人员','Unemployed',11),(612,'OCCUPATION','80','退（离）休人员','Retired',12),(613,'OCCUPATION','90','其他','Other',13),
 (701,'CONTACT_RELATION','1','配偶','Spouse',1),(702,'CONTACT_RELATION','2','子','Son',2),(703,'CONTACT_RELATION','3','女','Daughter',3),
 (704,'CONTACT_RELATION','4','孙子女','Grandchild',4),(705,'CONTACT_RELATION','5','父母','Parent',5),(706,'CONTACT_RELATION','6','祖父母','Grandparent',6),
 (707,'CONTACT_RELATION','7','兄弟姐妹','Sibling',7),(708,'CONTACT_RELATION','8','其他','Other',8),
 (801,'ABO','1','A 型','Type A',1),(802,'ABO','2','B 型','Type B',2),(803,'ABO','3','O 型','Type O',3),(804,'ABO','4','AB 型','Type AB',4),(805,'ABO','5','不详','Unknown',5),
 (901,'TITLE','231','主任医师','Chief Physician',1),(902,'TITLE','232','副主任医师','Associate Chief Physician',2),(903,'TITLE','233','主治医师','Attending Physician',3),
 (904,'TITLE','234','医师','Resident',4),(905,'TITLE','235','医士','Assistant Physician',5),
 (906,'TITLE','241','主任药师','Chief Pharmacist',6),(907,'TITLE','242','副主任药师','Associate Chief Pharmacist',7),(908,'TITLE','243','主管药师','Supervising Pharmacist',8),
 (909,'TITLE','244','药师','Pharmacist',9),(910,'TITLE','245','药士','Assistant Pharmacist',10),
 (911,'TITLE','251','主任护师','Chief Nurse',11),(912,'TITLE','252','副主任护师','Associate Chief Nurse',12),(913,'TITLE','253','主管护师','Supervising Nurse',13),
 (914,'TITLE','254','护师','Senior Nurse',14),(915,'TITLE','255','护士','Nurse',15),
 (916,'TITLE','261','主任技师','Chief Technologist',16),(917,'TITLE','262','副主任技师','Associate Chief Technologist',17),(918,'TITLE','263','主管技师','Supervising Technologist',18),
 (919,'TITLE','264','技师','Technologist',19),(920,'TITLE','265','技士','Assistant Technologist',20),
 (1001,'INSURANCE_TYPE','SELF','自费','Self-pay',1),(1002,'INSURANCE_TYPE','310','职工基本医疗保险','Employee Basic Medical Insurance',2),
 (1003,'INSURANCE_TYPE','390','城乡居民基本医疗保险','Urban and Rural Resident Basic Medical Insurance',3),
 (1101,'NATIONALITY','CHN','中国','China',1),(1102,'NATIONALITY','HKG','中国香港','Hong Kong, China',2),(1103,'NATIONALITY','MAC','中国澳门','Macao, China',3),
 (1104,'NATIONALITY','TWN','中国台湾','Taiwan, China',4),(1105,'NATIONALITY','USA','美国','United States',5),(1106,'NATIONALITY','GBR','英国','United Kingdom',6),
 (1107,'NATIONALITY','JPN','日本','Japan',7),(1108,'NATIONALITY','KOR','韩国','Republic of Korea',8),(1109,'NATIONALITY','RUS','俄罗斯','Russia',9);

INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (401,'ETHNICITY','01','汉族','Han',1),(402,'ETHNICITY','02','蒙古族','Mongol',2),(403,'ETHNICITY','03','回族','Hui',3),(404,'ETHNICITY','04','藏族','Tibetan',4),
 (405,'ETHNICITY','05','维吾尔族','Uyghur',5),(406,'ETHNICITY','06','苗族','Miao',6),(407,'ETHNICITY','07','彝族','Yi',7),(408,'ETHNICITY','08','壮族','Zhuang',8),
 (409,'ETHNICITY','09','布依族','Bouyei',9),(410,'ETHNICITY','10','朝鲜族','Korean',10),(411,'ETHNICITY','11','满族','Manchu',11),(412,'ETHNICITY','12','侗族','Dong',12),
 (413,'ETHNICITY','13','瑶族','Yao',13),(414,'ETHNICITY','14','白族','Bai',14),(415,'ETHNICITY','15','土家族','Tujia',15),(416,'ETHNICITY','16','哈尼族','Hani',16),
 (417,'ETHNICITY','17','哈萨克族','Kazakh',17),(418,'ETHNICITY','18','傣族','Dai',18),(419,'ETHNICITY','19','黎族','Li',19),(420,'ETHNICITY','20','傈僳族','Lisu',20),
 (421,'ETHNICITY','21','佤族','Va',21),(422,'ETHNICITY','22','畲族','She',22),(423,'ETHNICITY','23','高山族','Gaoshan',23),(424,'ETHNICITY','24','拉祜族','Lahu',24),
 (425,'ETHNICITY','25','水族','Sui',25),(426,'ETHNICITY','26','东乡族','Dongxiang',26),(427,'ETHNICITY','27','纳西族','Naxi',27),(428,'ETHNICITY','28','景颇族','Jingpo',28),
 (429,'ETHNICITY','29','柯尔克孜族','Kirgiz',29),(430,'ETHNICITY','30','土族','Tu',30),(431,'ETHNICITY','31','达斡尔族','Daur',31),(432,'ETHNICITY','32','仫佬族','Mulao',32),
 (433,'ETHNICITY','33','羌族','Qiang',33),(434,'ETHNICITY','34','布朗族','Blang',34),(435,'ETHNICITY','35','撒拉族','Salar',35),(436,'ETHNICITY','36','毛南族','Maonan',36),
 (437,'ETHNICITY','37','仡佬族','Gelao',37),(438,'ETHNICITY','38','锡伯族','Xibe',38),(439,'ETHNICITY','39','阿昌族','Achang',39),(440,'ETHNICITY','40','普米族','Pumi',40),
 (441,'ETHNICITY','41','塔吉克族','Tajik',41),(442,'ETHNICITY','42','怒族','Nu',42),(443,'ETHNICITY','43','乌孜别克族','Uzbek',43),(444,'ETHNICITY','44','俄罗斯族','Russian',44),
 (445,'ETHNICITY','45','鄂温克族','Ewenki',45),(446,'ETHNICITY','46','德昂族','De''ang',46),(447,'ETHNICITY','47','保安族','Bonan',47),(448,'ETHNICITY','48','裕固族','Yugur',48),
 (449,'ETHNICITY','49','京族','Gin',49),(450,'ETHNICITY','50','塔塔尔族','Tatar',50),(451,'ETHNICITY','51','独龙族','Derung',51),(452,'ETHNICITY','52','鄂伦春族','Oroqen',52),
 (453,'ETHNICITY','53','赫哲族','Hezhen',53),(454,'ETHNICITY','54','门巴族','Monba',54),(455,'ETHNICITY','55','珞巴族','Lhoba',55),(456,'ETHNICITY','56','基诺族','Jino',56);

-- ---------- 权限菜单 ----------
-- grant_kind 决定该权限只能授予哪一类角色（三员分立）
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 -- 患者（业务）
 (1000,'patient',            '患者管理',   'Patients',            'MENU',  NULL,       NULL,            'User',      10,'BUSINESS'),
 (1001,'patient:list',       '患者建档',   'Patient Registry',    'MENU',  'patient',  '/patients',     NULL,        1, 'BUSINESS'),
 (1002,'patient:edit',       '建档与修改', 'Create / Edit',       'BUTTON','patient:list',NULL,         NULL,        1, 'BUSINESS'),
 (1003,'patient:merge',      '档案合并',   'Merge Records',       'BUTTON','patient:list',NULL,         NULL,        2, 'BUSINESS'),
 (1004,'patient:sensitive',  '查看敏感信息','View Sensitive Data','BUTTON','patient:list',NULL,         NULL,        3, 'BUSINESS'),
 -- 机构人员（系统管理员）
 (2000,'org',                '机构人员',   'Organization',        'MENU',  NULL,       NULL,            'OfficeBuilding',80,'SYS_ADMIN'),
 (2001,'org:institution',    '机构信息',   'Institution',         'MENU',  'org',      '/org/institution',NULL,      1, 'SYS_ADMIN'),
 (2002,'org:dept',           '科室病区',   'Departments & Wards', 'MENU',  'org',      '/org/depts',    NULL,        2, 'SYS_ADMIN'),
 (2003,'org:staff',          '人员档案',   'Staff',               'MENU',  'org',      '/org/staff',    NULL,        3, 'SYS_ADMIN'),
 -- 系统管理（系统管理员）
 (3000,'system',             '系统管理',   'System',              'MENU',  NULL,       NULL,            'Setting',   90,'SYS_ADMIN'),
 (3001,'system:user',        '账号管理',   'Accounts',            'MENU',  'system',   '/system/users', NULL,        1, 'SYS_ADMIN'),
 (3002,'system:role',        '角色管理',   'Roles',               'MENU',  'system',   '/system/roles', NULL,        2, 'SYS_ADMIN'),
 (3003,'system:dict',        '字典管理',   'Dictionaries',        'MENU',  'system',   '/system/dicts', NULL,        3, 'SYS_ADMIN'),
 (3004,'system:param',       '系统参数',   'System Parameters',   'MENU',  'system',   '/system/params',NULL,        4, 'SYS_ADMIN'),
 -- 安全管理（安全管理员）
 (4000,'security',           '安全管理',   'Security',            'MENU',  NULL,       NULL,            'Lock',      91,'SEC_ADMIN'),
 (4001,'security:grant',     '授权管理',   'Authorization',       'MENU',  'security', '/security/grants',NULL,      1, 'SEC_ADMIN'),
 (4002,'security:policy',    '安全策略',   'Security Policy',     'MENU',  'security', '/security/policy',NULL,      2, 'SEC_ADMIN'),
 (4003,'security:unlock',    '账号解锁',   'Unlock Accounts',     'BUTTON','security:grant',NULL,       NULL,        1, 'SEC_ADMIN'),
 -- 审计（审计管理员）
 (5000,'audit',              '安全审计',   'Audit',               'MENU',  NULL,       NULL,            'Document',  92,'AUDIT_ADMIN'),
 (5001,'audit:log',          '审计日志',   'Audit Log',           'MENU',  'audit',    '/audit/logs',   NULL,        1, 'AUDIT_ADMIN');

-- ---------- 内置角色 ----------
INSERT INTO sys_role (id, org_id, code, name, name_en, role_kind, builtin, remark) VALUES
 (1, 1, 'SYS_ADMIN',   '系统管理员', 'System Administrator',   'SYS_ADMIN',   1, '账号、角色、字典、参数；不能查看审计日志、不能授权'),
 (2, 1, 'SEC_ADMIN',   '安全管理员', 'Security Administrator', 'SEC_ADMIN',   1, '授权、安全策略、解锁；不能做业务操作'),
 (3, 1, 'AUDIT_ADMIN', '审计管理员', 'Audit Administrator',    'AUDIT_ADMIN', 1, '只读查看审计日志'),
 (11,1, 'REGISTRAR',   '挂号收费员', 'Registration / Cashier', 'BUSINESS',    1, NULL),
 (12,1, 'DOCTOR_OPD',  '门诊医生',   'Outpatient Doctor',      'BUSINESS',    1, NULL),
 (13,1, 'DOCTOR_IPD',  '住院医生',   'Inpatient Doctor',       'BUSINESS',    1, NULL),
 (14,1, 'NURSE_TRIAGE','分诊护士',   'Triage Nurse',           'BUSINESS',    1, NULL),
 (15,1, 'NURSE_WARD',  '病区护士',   'Ward Nurse',             'BUSINESS',    1, NULL),
 (16,1, 'PHARMACIST',  '药剂师',     'Pharmacist',             'BUSINESS',    1, NULL),
 (17,1, 'WAREHOUSE',   '药库管理员', 'Drug Warehouse Keeper',  'BUSINESS',    1, NULL),
 (18,1, 'QC',          '病案质控员', 'Record QC Officer',      'BUSINESS',    1, NULL),
 (19,1, 'FINANCE',     '财务运营',   'Finance / Operations',   'BUSINESS',    1, NULL),
 (20,1, 'LEADER',      '院领导',     'Hospital Management',    'BUSINESS',    1, NULL);

INSERT INTO sys_role_permission (role_id, perm_code)
SELECT 1, code FROM sys_permission WHERE grant_kind = 'SYS_ADMIN';
INSERT INTO sys_role_permission (role_id, perm_code)
SELECT 2, code FROM sys_permission WHERE grant_kind = 'SEC_ADMIN';
INSERT INTO sys_role_permission (role_id, perm_code)
SELECT 3, code FROM sys_permission WHERE grant_kind = 'AUDIT_ADMIN';
-- 患者建档：挂号收费员、医生、护士
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (11,'patient'),(11,'patient:list'),(11,'patient:edit'),(11,'patient:merge'),(11,'patient:sensitive'),
 (12,'patient'),(12,'patient:list'),(12,'patient:edit'),
 (13,'patient'),(13,'patient:list'),(13,'patient:edit'),
 (14,'patient'),(14,'patient:list'),(14,'patient:edit'),
 (15,'patient'),(15,'patient:list');
