package com.kb.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BoilerplateCleanerTest {

    @Test
    @DisplayName("律所页脚（地址+电话+页码）整行剔除")
    void dropsLawFirmFooter() {
        String text = "第二百三十四条【故意伤害罪】故意伤害他人身体的，处三年以下有期徒刑、拘役或者管制。\n"
                + "赵荔律师团队|北京市朝阳区东四环中路37号京师律师大厦 100025|电话：010-50959905 53 / 101\n"
                + "第二百三十五条【强奸罪】以暴力、胁迫或者其他手段强奸妇女的，处三年以上十年以下有期徒刑。";
        String out = BoilerplateCleaner.clean(text);
        assertFalse(out.contains("京师律师大厦"));
        assertFalse(out.contains("010-50959905"));
        assertTrue(out.contains("故意伤害他人身体的"));
        assertTrue(out.contains("第二百三十五条"));
    }

    @Test
    @DisplayName("纯页码行与版权行剔除")
    void dropsPageMarkAndCopyright() {
        assertEquals("正文内容", BoilerplateCleaner.clean("正文内容\n53 / 101\n版权所有 © 某某团队 2026"));
        assertFalse(BoilerplateCleaner.isBoilerplate("参见第 53 / 101 号判例的完整论述以及相关附随说明内容一并阅读。"));
    }

    @Test
    @DisplayName("含电话号码的正常长正文不误伤")
    void keepsLongContentWithPhone() {
        String line = "当事人应当在一审宣判前向人民法院提交书面材料，联系人应当携带身份证原件前往立案庭办理相关手续，"
                + "如对管辖有异议可以在答辩期内提出书面申请并由合议庭进行审查，逾期未提出的视为放弃异议权利，联系电话应当在材料中如实填写以便法院通知补充材料。";
        assertFalse(BoilerplateCleaner.isBoilerplate(line));
    }

    @Test
    @DisplayName("全部为页脚时回退原文，不产出空串")
    void fallsBackWhenAllBoilerplate() {
        String text = "电话：010-50959905\n53 / 101";
        assertEquals(text, BoilerplateCleaner.clean(text));
    }
}
