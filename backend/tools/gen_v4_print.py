"""生成 V4__print_template.sql 中的默认打印模板（JSON 布局，单位 mm）。仅用于生成迁移脚本，已发布后不要再改 V4，改动写新版本。"""
import json, sys

def t(i, x, y, w, h, text, fs=9, bold=False, align='left', **kw):
    return dict(id=i, type='text', x=x, y=y, w=w, h=h, text=text, fontSize=fs, bold=bold, align=align, **kw)
def line(i, x, y, w, h=0.3):
    return dict(id=i, type='line', x=x, y=y, w=w, h=h)

T = []
# 患者条码标签 50x30
T.append(('PATIENT_LABEL_DEFAULT', '患者条码标签', 'Patient Barcode Label', 'PATIENT_LABEL', 50, 30, [
    t('e1', 2, 1.5, 46, 5, '{{patient.name}}  {{patient.genderName}}  {{patient.ageText}}', 10, True),
    t('e2', 2, 7, 46, 4, '病历号 {{patient.patientNo}}', 8),
    dict(id='e3', type='barcode', x=2, y=11.5, w=46, h=13, field='patient.patientNo', showText=True),
    t('e4', 2, 25.5, 46, 3.5, '{{org.name}}', 6, align='center'),
]))
# 腕带 200x25
T.append(('WRISTBAND_DEFAULT', '住院腕带', 'Inpatient Wristband', 'WRISTBAND', 200, 25, [
    t('e1', 32, 2, 76, 7, '{{patient.name}}', 14, True),
    t('e2', 32, 10, 76, 5, '{{patient.genderName}}  {{patient.ageText}}  {{inpatient.wardName}} {{inpatient.bedNo}}床', 9),
    t('e3', 32, 16, 76, 5, '住院号 {{inpatient.admissionNo}}  入院 {{inpatient.admitTime|date}}', 9),
    dict(id='e4', type='qrcode', x=110, y=2, w=21, h=21, field='inpatient.admissionNo'),
    t('e5', 134, 3, 60, 6, '{{patient.allergyText}}', 10, True),
    t('e6', 134, 16, 60, 5, '{{org.name}}', 8),
]))
# 挂号单 80mm 热敏
T.append(('REG_SLIP_DEFAULT', '挂号单（80mm）', 'Registration Slip (80 mm)', 'REG_SLIP', 80, 110, [
    t('e1', 4, 3, 72, 6, '{{org.name}}', 12, True, 'center'),
    t('e2', 4, 10, 72, 5, '门诊挂号单', 10, False, 'center'),
    line('e3', 4, 16.5, 72),
    t('e4', 4, 19, 72, 5, '病历号：{{patient.patientNo}}'),
    t('e5', 4, 25, 72, 5, '姓名：{{patient.name}}  {{patient.genderName}}  {{patient.ageText}}'),
    t('e6', 4, 31, 72, 5, '科室：{{visit.deptName}}'),
    t('e7', 4, 37, 72, 5, '医生：{{visit.doctorName}}（{{visit.regTypeName}}）'),
    t('e8', 4, 44, 72, 10, '就诊序号 {{visit.queueNo}}', 16, True, 'center'),
    t('e9', 4, 56, 72, 5, '挂号费：{{visit.fee|money}} 元'),
    t('e10', 4, 62, 72, 5, '时间：{{visit.regTime|datetime}}'),
    dict(id='e11', type='barcode', x=10, y=69, w=60, h=14, field='visit.visitNo', showText=True),
    line('e12', 4, 86, 72),
    t('e13', 4, 88, 72, 8, '请按序号候诊；当日有效。', 8, False, 'center'),
]))
# 处方笺 A5
T.append(('PRESCRIPTION_DEFAULT', '处方笺（A5）', 'Prescription (A5)', 'PRESCRIPTION', 148, 210, [
    t('e1', 10, 8, 128, 7, '{{org.name}}', 14, True, 'center'),
    t('e2', 10, 16, 128, 6, '处 方 笺', 12, True, 'center'),
    dict(id='e3', type='rect', x=118, y=8, w=20, h=8),
    t('e4', 118, 9.5, 20, 5, '{{rx.typeName}}', 10, True, 'center'),
    t('e5', 10, 25, 64, 5, '科别：{{visit.deptName}}'),
    t('e6', 74, 25, 64, 5, '门诊号：{{visit.visitNo}}'),
    t('e7', 10, 31, 64, 5, '姓名：{{patient.name}}'),
    t('e8', 74, 31, 32, 5, '性别：{{patient.genderName}}'),
    t('e9', 106, 31, 32, 5, '年龄：{{patient.ageText}}'),
    t('e10', 10, 37, 128, 5, '临床诊断：{{rx.diagnosis}}'),
    t('e11', 10, 43, 128, 5, '开具日期：{{rx.time|date}}'),
    line('e12', 10, 49.5, 128, 0.4),
    t('e13', 10, 51, 14, 8, 'Rp', 16, True),
    dict(id='e14', type='table', x=14, y=60, w=124, h=105, field='rx.items', fontSize=9, header=False, headerHeight=0, rowHeight=11,
         columns=[dict(title='药品', width=64, text='{{name}}  {{spec}}', align='left'),
                  dict(title='数量', width=18, text='×{{qty}}{{unit}}', align='right'),
                  dict(title='用法', width=42, text='{{usage}}', align='left')]),
    line('e15', 10, 168, 128, 0.4),
    t('e16', 10, 170, 64, 5, '医师：{{rx.doctorName}}'),
    t('e17', 74, 170, 64, 5, '金额：{{rx.amount|money}} 元'),
    t('e18', 10, 176, 64, 5, '审核药师：{{rx.reviewerName}}'),
    t('e19', 74, 176, 64, 5, '调配/核对发药：'),
    t('e20', 10, 196, 128, 5, '第 {{page}} / {{pages}} 页', 8, False, 'center'),
]))
# 门诊费用清单 80mm
T.append(('CHARGE_LIST_DEFAULT', '门诊费用清单（80mm）', 'Outpatient Charge List (80 mm)', 'CHARGE_LIST', 80, 140, [
    t('e1', 4, 3, 72, 6, '{{org.name}}', 12, True, 'center'),
    t('e2', 4, 10, 72, 5, '门诊费用清单', 10, False, 'center'),
    t('e3', 4, 17, 72, 5, '病历号：{{patient.patientNo}}  {{patient.name}}'),
    t('e4', 4, 23, 72, 5, '结算号：{{settle.settleNo}}'),
    line('e5', 4, 29, 72),
    dict(id='e6', type='table', x=4, y=30, w=72, h=70, field='settle.items', fontSize=8, header=True, headerHeight=5, rowHeight=5,
         columns=[dict(title='项目', width=36, text='{{name}}', align='left'),
                  dict(title='数量', width=12, text='{{qty}}', align='right'),
                  dict(title='单价', width=12, text='{{price}}', align='right'),
                  dict(title='金额', width=12, text='{{amount|money}}', align='right')]),
    line('e7', 4, 101, 72),
    t('e8', 4, 103, 72, 5, '合计：{{settle.total|money}}  医保支付：{{settle.insurancePay|money}}'),
    t('e9', 4, 109, 72, 5, '个人支付：{{settle.selfPay|money}}  支付方式：{{settle.payMethodName}}'),
    t('e10', 4, 115, 72, 5, '收费员：{{settle.cashierName}}  {{settle.time|datetime}}', 8),
    t('e11', 4, 124, 72, 5, '电子票据请扫码或在公众号查询', 8, False, 'center'),
    t('e12', 4, 130, 72, 4, '第 {{page}} / {{pages}} 页', 7, False, 'center'),
]))

def q(s): return "'" + s.replace("'", "''") + "'"
out = ["INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES"]
rows = []
for i, (code, zh, en, biz, w, h, els) in enumerate(T, 1):
    content = json.dumps({'elements': els}, ensure_ascii=False, separators=(',', ':'))
    rows.append(f" ({i},1,{q(code)},{q(zh)},{q(en)},{q(biz)},{w},{h},{q(content)},1,1)")
out.append(",\n".join(rows) + ";")
sys.stdout.write("\n".join(out) + "\n")
