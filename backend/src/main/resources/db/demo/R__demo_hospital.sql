-- 演示数据：虚拟二级综合医院（仅 dev/demo 环境加载，生产环境不加载）
-- 可重复执行迁移（R__）：在所有版本迁移之后运行，内容变化时重新执行，因此必须幂等
UPDATE org_institution SET name = '演示综合医院', name_en = 'Demo General Hospital', short_name = '演示医院',
  grade = '二级甲等', address = '演示市健康路 1 号', phone = '0000-00000000' WHERE id = 1;

INSERT INTO org_dept (id, org_id, code, name, name_en, pinyin, dept_category, unit_type, parent_id, outpatient, inpatient, sort_no) VALUES
 (100,1,'D0100','内科','Internal Medicine','NK','CLINICAL','DEPT',NULL,1,1,1),
 (101,1,'D0101','外科','Surgery','WK','CLINICAL','DEPT',NULL,1,1,2),
 (102,1,'D0102','妇产科','Obstetrics & Gynecology','FCK','CLINICAL','DEPT',NULL,1,1,3),
 (103,1,'D0103','儿科','Pediatrics','EK','CLINICAL','DEPT',NULL,1,1,4),
 (104,1,'D0104','中医科','Traditional Chinese Medicine','ZYK','CLINICAL','DEPT',NULL,1,0,5),
 (105,1,'D0105','急诊科','Emergency','JZK','CLINICAL','DEPT',NULL,1,0,6),
 (106,1,'D0106','康复医学科','Rehabilitation Medicine','KFYXK','CLINICAL','DEPT',NULL,1,0,7),
 (107,1,'D0107','五官科','ENT, Ophthalmology & Stomatology','WGK','CLINICAL','DEPT',NULL,1,0,8),
 (108,1,'D0108','健康管理中心','Health Management Center','JKGLZX','CLINICAL','DEPT',NULL,0,0,9),
 (200,1,'W0201','内科病区','Internal Medicine Ward','NKBQ','CLINICAL','WARD',100,0,1,10),
 (201,1,'W0202','外科病区','Surgical Ward','WKBQ','CLINICAL','WARD',101,0,1,11),
 (202,1,'W0203','妇儿病区','Women & Children Ward','FEBQ','CLINICAL','WARD',102,0,1,12),
 (300,1,'D0300','检验科','Clinical Laboratory','JYK','MEDTECH','EXEC',NULL,0,0,20),
 (301,1,'D0301','放射科','Radiology','FSK','MEDTECH','EXEC',NULL,0,0,21),
 (302,1,'D0302','超声科','Ultrasound','CSK','MEDTECH','EXEC',NULL,0,0,22),
 (303,1,'D0303','功能检查科','Functional Diagnostics','GNJCK','MEDTECH','EXEC',NULL,0,0,23),
 (304,1,'D0304','手术麻醉科','Operating Room & Anesthesia','SSMZK','MEDTECH','EXEC',NULL,0,0,24),
 (305,1,'D0305','内镜中心','Endoscopy Center','NJZX','MEDTECH','EXEC',NULL,0,0,25),
 (400,1,'P0400','门诊药房','Outpatient Pharmacy','MZYF','MEDTECH','PHARMACY',NULL,0,0,30),
 (401,1,'P0401','住院药房','Inpatient Pharmacy','ZYYF','MEDTECH','PHARMACY',NULL,0,0,31),
 (402,1,'P0402','中药房','TCM Pharmacy','ZYF','MEDTECH','PHARMACY',NULL,0,0,32),
 (410,1,'K0410','药库','Drug Warehouse','YK','LOGISTICS','WAREHOUSE',NULL,0,0,33),
 (411,1,'K0411','物资库','Supplies Warehouse','WZK','LOGISTICS','WAREHOUSE',NULL,0,0,34),
 (500,1,'C0500','门诊收费处','Outpatient Cashier','MZSFC','ADMIN','CASHIER',NULL,0,0,40),
 (501,1,'C0501','住院收费处','Inpatient Cashier','ZYSFC','ADMIN','CASHIER',NULL,0,0,41),
 (600,1,'D0600','医务科','Medical Affairs','YWK','ADMIN','DEPT',NULL,0,0,50),
 (601,1,'D0601','信息科','Information Technology','XXK','ADMIN','DEPT',NULL,0,0,51),
 (602,1,'D0602','财务科','Finance','CWK','ADMIN','DEPT',NULL,0,0,52),
 (603,1,'D0603','病案室','Medical Records','BAS','ADMIN','DEPT',NULL,0,0,53)
ON CONFLICT (id) DO NOTHING;
