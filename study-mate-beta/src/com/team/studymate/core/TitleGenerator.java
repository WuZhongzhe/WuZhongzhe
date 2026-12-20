package com.team.studymate.core;

/**
 * 由会话的第一句用户输入生成可读的中文标题，替代随机 ID。
 * 纯规则实现，离线模式与在线模式表现一致，不额外请求模型。
 */
public final class TitleGenerator {

    private static final String[] COURSES = {"数据结构", "离散数学", "编译原理", "操作系统",
            "计算机网络", "数据库原理", "线性代数", "概率论", "软件工程", "算法", "高数", "数据库"};

    private static final int MAX_LENGTH = 16;

    private TitleGenerator() {
    }

    public static String from(String firstMessage) {
        String text = firstMessage == null ? "" : firstMessage.trim();
        if (text.isEmpty()) {
            return "新会话";
        }
        String course = courseOf(text);
        String intent = intentOf(text);
        String title = course.isEmpty() ? intent : course + " · " + intent;
        title = title.replaceAll("[\\s，,。;；!！?？:：]+$", "").trim();
        if (title.length() > MAX_LENGTH) {
            title = title.substring(0, MAX_LENGTH - 1) + "…";
        }
        return title.isEmpty() ? "新会话" : title;
    }

    private static String courseOf(String text) {
        for (String name : COURSES) {
            if (text.contains(name)) {
                return name;
            }
        }
        return "";
    }

    private static String intentOf(String text) {
        if (containsAny(text, "导出", "学习报告", "生成报告", "总结学习")) {
            return "学习报告";
        }
        if (containsAny(text, "顺延", "推迟", "改到", "改为", "调整计划")) {
            return "计划调整";
        }
        if (containsAny(text, "删除计划", "清除计划", "清空计划")) {
            return "计划清理";
        }
        if (containsAny(text, "删掉", "删除课程", "移除课程", "删")) {
            return "内容删除";
        }
        if (containsAny(text, "复习", "备考", "安排复习", "制定", "计划", "准备考")) {
            return "复习计划";
        }
        if (containsAny(text, "今天", "今日", "安排", "概览", "有什么")) {
            return "今日安排";
        }
        if (containsAny(text, "任务", "作业", "实验报告", "ddl", "DDL", "截止", "交")) {
            return "任务记录";
        }
        if (containsAny(text, "课表", "上课", "有课", "星期", "周")) {
            return "课表录入";
        }
        if (containsAny(text, "修改", "改名", "地点", "教室")) {
            return "信息修改";
        }
        return "学习咨询";
    }

    private static boolean containsAny(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }
}
