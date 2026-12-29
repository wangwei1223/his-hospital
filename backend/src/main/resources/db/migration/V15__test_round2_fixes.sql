-- 1B 第二轮测试问题修复
-- DEF-010：中药处方剂型 HERB_GRANULE（12 位）超出 varchar(10)，保存配方颗粒处方报错
ALTER TABLE cln_prescription ALTER COLUMN herb_form TYPE varchar(20);

-- DEF-012：处方笺增加"组"列（同组药品显示组号），用法列同时修正宽度。
-- 只改未被医院修改过的内置模板（revision = 1 且列定义仍是出厂内容）；已自定义的模板不动，由医院在模板设计器中自行添加。
UPDATE print_template
   SET content = REPLACE(content,
         '"columns":[{"title":"药品","width":64,"text":"{{name}}  {{spec}}","align":"left"},{"title":"数量","width":18,"text":"×{{qty}}{{unit}}","align":"right"},{"title":"用法","width":42,"text":"{{usage}}","align":"left"}]',
         '"columns":[{"title":"组","width":6,"text":"{{group}}","align":"center"},{"title":"药品","width":60,"text":"{{name}}  {{spec}}","align":"left"},{"title":"数量","width":17,"text":"×{{qty}}{{unit}}","align":"right"},{"title":"用法","width":41,"text":"{{usage}}","align":"left"}]'),
       updated_at = CURRENT_TIMESTAMP
 WHERE code = 'PRESCRIPTION_DEFAULT' AND revision = 1 AND deleted = 0;

-- DEF-013：门诊费用清单（80 mm）金额列过窄，重新分配列宽（总宽 72 mm 不变）；同样只改未自定义的内置模板
UPDATE print_template
   SET content = REPLACE(content,
         '"columns":[{"title":"项目","width":36,"text":"{{name}}","align":"left"},{"title":"数量","width":12,"text":"{{qty}}","align":"right"},{"title":"单价","width":12,"text":"{{price}}","align":"right"},{"title":"金额","width":12,"text":"{{amount|money}}","align":"right"}]',
         '"columns":[{"title":"项目","width":30,"text":"{{name}}","align":"left"},{"title":"数量","width":10,"text":"{{qty}}","align":"right"},{"title":"单价","width":15,"text":"{{price}}","align":"right"},{"title":"金额","width":17,"text":"{{amount|money}}","align":"right"}]'),
       updated_at = CURRENT_TIMESTAMP
 WHERE code = 'CHARGE_LIST_DEFAULT' AND revision = 1 AND deleted = 0;
