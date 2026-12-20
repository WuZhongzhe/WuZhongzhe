package com.team.studymate.llm;

import com.team.studymate.util.ClassSchedule;
import com.team.studymate.util.Json;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 规则式模型客户端，用于没有配置 API Key 时的离线演示与自动化测试。
 * 它按关键词判断用户意图并生成工具调用，工具本身仍由 AgentEngine 真实执行，
 * 因此离线模式下依然可以完整演示「理解意图 → 调用工具 → 汇总结果」的链路。
 */
public class RuleBasedLlmClient implements LlmClient {

    private static final Pattern EXPRESSION_PATTERN = Pattern.compile("[0-9(][0-9+\\-*/().%\\s]*[0-9)]");
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    @Override
    public String describe() {
        return "离线规则引擎（未配置 API Key）";
    }

    @Override
    public LlmResponse chat(List<ChatMessage> messages, List<Object> tools) {
        ChatMessage last = messages.isEmpty() ? null : messages.get(messages.size() - 1);
        if (last != null && last.role() == ChatMessage.Role.TOOL) {
            return new LlmResponse(summarize(last), null);
        }
        String input = last == null ? "" : String.valueOf(last.content());
        ToolCall call = detectToolCall(input);
        if (call == null) {
            return new LlmResponse(plainReply(input), null);
        }
        return new LlmResponse("", new ArrayList<>(Arrays.asList(call)));
    }

    /** 工具已执行完毕，把结果整理成自然语言回复。 */
    private String summarize(ChatMessage message) {
        return "已调用工具 " + message.toolName() + "，结果如下：\n" + message.content();
    }

    private String plainReply(String input) {
        return "当前运行在离线演示模式（未配置大模型 API Key），我只能按关键词触发工具。"
                + "你可以试试：『下周三前要交编译原理实验报告』『周三上午有数据结构』"
                + "『帮我制定复习离散数学的计划，10天后考试』『今天有什么安排』『看看我的任务』。"
                + (input.isEmpty() ? "" : "（收到：" + input + "）");
    }

    private ToolCall detectToolCall(String input) {
        // 课程的修改与删除要放在最前，否则「删除数据结构」会被当成查课表，
        // 「改离散数学复习计划」又会被课程分支抢走。
        if (isCourseMutation(input)) {
            return courseMutationCall(input);
        }
        // 「顺延今天」「今天的学习项做完了」不能再落到生成计划分支。
        if (isPlanItemMutation(input)) {
            return planItemMutationCall(input);
        }
        if (input.contains("计划") || input.contains("复习") || input.contains("备考") || input.contains("准备考")) {
            if (isPlanDeletion(input)) {
                return new ToolCall(null, "remove_plan", Json.write(planDeletionArguments(input)));
            }
            if (input.contains("进度") || input.contains("看看计划") || input.contains("有哪些计划")) {
                return new ToolCall(null, "list_plans", "{}");
            }
            return new ToolCall(null, "create_plan", Json.write(planArguments(input)));
        }
        if (input.contains("今天") || input.contains("安排") || input.contains("概览")) {
            return new ToolCall(null, "today_overview", "{}");
        }
        // “周三上午08:00有数据结构”这类说法没有“课程”二字，靠课程名 + 时间线索识别
        if (input.contains("课表") || input.contains("课程") || input.contains("上课")
                || (mentionsCourse(input) && hasTimeHint(input))
                || ClassSchedule.mentions(input)) {
            if (input.contains("加") || input.contains("添加") || input.contains("有") || input.contains("排")) {
                return new ToolCall(null, "add_course", Json.write(courseArguments(input)));
            }
            return new ToolCall(null, "list_courses", "{}");
        }
        if (input.contains("任务") || input.contains("作业") || input.contains("ddl")
                || input.contains("DDL") || input.contains("实验报告") || input.contains("交")) {
            if (input.contains("完成") || input.contains("做完") || input.contains("搞定")) {
                return new ToolCall(null, "complete_task", Json.write(arguments("keyword", firstKeyword(input))));
            }
            if (input.contains("删")) {
                return new ToolCall(null, "remove_task", Json.write(arguments("keyword", firstKeyword(input))));
            }
            if (input.contains("看看") || input.contains("有哪些") || input.contains("清单") || input.contains("列表")) {
                return new ToolCall(null, "list_tasks", "{}");
            }
            return new ToolCall(null, "add_task", Json.write(taskArguments(input)));
        }
        if (input.contains("报告") || input.contains("导出")) {
            return new ToolCall(null, "export_report", "{}");
        }
        if (input.contains("几点") || input.contains("几号") || input.contains("时间")) {
            return new ToolCall(null, "current_time", "{}");
        }
        Matcher matcher = EXPRESSION_PATTERN.matcher(input);
        if (matcher.find()) {
            String expression = matcher.group().trim();
            if (expression.matches(".*[+\\-*/%].*")) {
                return new ToolCall(null, "calculate", Json.write(arguments("expression", expression)));
            }
        }
        return null;
    }

    /** 课程变更意图：必须落在课程上下文里，且不能抢走计划与任务的删除说法。 */
    private static boolean isCourseMutation(String input) {
        if (input.contains("计划") || input.contains("任务") || input.contains("作业")) {
            return false;
        }
        boolean courseContext = input.contains("课") || mentionsCourse(input);
        if (!courseContext) {
            return false;
        }
        boolean delete = input.contains("删") || input.contains("去掉")
                || input.contains("移除") || input.contains("清空");
        boolean update = input.contains("修改") || input.contains("改成")
                || input.contains("改为") || input.contains("改到")
                || input.contains("改名") || input.contains("调整")
                || input.contains("换到") || input.contains("换成");
        return delete || update;
    }

    private static ToolCall courseMutationCall(String input) {
        boolean delete = input.contains("删") || input.contains("去掉")
                || input.contains("移除") || input.contains("清空");
        Map<String, Object> map = Json.obj();
        String keyword = courseMutationKeyword(input);
        if (!keyword.isEmpty()) {
            map.put("keyword", keyword);
        }
        if (delete) {
            if (input.contains("全部") || input.contains("所有") || input.contains("清空")) {
                map.put("all", "true");
            }
            return new ToolCall(null, "remove_course", Json.write(map));
        }
        addCourseUpdateFields(map, input);
        return new ToolCall(null, "update_course", Json.write(map));
    }

    /** 定位课程：优先「第 N 门」，其次已知课程名，最后是「把 X 改成 Y」里的 X。 */
    private static String courseMutationKeyword(String input) {
        Matcher ordinal = Pattern.compile("第\\s*([0-9一二三四五六七八九十]+)\\s*[门条个]").matcher(input);
        if (ordinal.find()) {
            return String.valueOf(chineseNumber(ordinal.group(1)));
        }
        for (String name : KNOWN_COURSES) {
            if (input.contains(name)) {
                return name;
            }
        }
        Matcher before = Pattern.compile("(?:把|将)\\s*([^\\s，,。]+?)(?:的)?(?:课程|课)?(?=改成|改为|改到|改名|删除|删掉|去掉|移除|调整|换成|换到)").matcher(input);
        return before.find() ? before.group(1) : "";
    }

    private static int chineseNumber(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException ignored) {
            // 中文数字按常见十个序号处理
        }
        String[] names = {"一", "二", "三", "四", "五", "六", "七", "八", "九", "十"};
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(raw)) {
                return i + 1;
            }
        }
        return 0;
    }

    /** 从一句话里挑出真正要改的字段；时间、地点、星期与改名互不覆盖。 */
    private static void addCourseUpdateFields(Map<String, Object> map, String input) {
        Matcher period = Pattern.compile("(\\d{1,2}:\\d{2})\\s*[-~到]\\s*(\\d{1,2}:\\d{2})").matcher(input);
        if (period.find()) {
            map.put("startTime", period.group(1));
            map.put("endTime", period.group(2));
        } else {
            ClassSchedule.Span span = ClassSchedule.parse(input);
            if (span != null) {
                map.put("startTime", span.start());
                map.put("endTime", span.end());
            }
        }
        Matcher weekday = Pattern.compile("(?:改到|调到|换到)\\s*(?:周|星期|礼拜)([一二三四五六日天1-7])").matcher(input);
        if (weekday.find()) {
            map.put("dayOfWeek", String.valueOf(weekdayNumber(weekday.group(1))));
        }
        Matcher place = Pattern.compile("(?:地点|教室)\\s*(?:改)?(?:成|为|到)?\\s*([A-Za-z0-9\\u4e00-\\u9fa5]+)").matcher(input);
        if (place.find()) {
            map.put("location", place.group(1));
        }
        if (map.containsKey("startTime") || map.containsKey("dayOfWeek") || map.containsKey("location")) {
            return;
        }
        Matcher rename = Pattern.compile("改(?:名为|成|为|名)\\s*([^\\s，,。\\d:]+)").matcher(input);
        if (rename.find()) {
            String value = rename.group(1).replaceAll("(课程|课)$", "");
            if (!value.isEmpty()) {
                map.put("name", value);
            }
        }
    }

    private static int weekdayNumber(String raw) {
        if (raw.matches("[1-7]")) {
            return Integer.parseInt(raw);
        }
        String[] names = {"一", "二", "三", "四", "五", "六", "日", "天"};
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(raw)) {
                return i < 7 ? i + 1 : 7;
            }
        }
        return 1;
    }

    /** 删除类说法要优先于生成计划，否则「清除计划」会被当成制定一个叫「清除」的计划。 */
    private static boolean isPlanDeletion(String input) {
        return input.contains("删") || input.contains("清除") || input.contains("清空")
                || input.contains("去掉") || input.contains("移除") || input.contains("取消");
    }

    private static Map<String, Object> planDeletionArguments(String input) {
        Map<String, Object> map = Json.obj();
        if (input.contains("全部") || input.contains("所有")
                || input.contains("清空") || input.contains("清除")) {
            map.put("all", "true");
            return map;
        }
        String[] chineseNumbers = {"一", "二", "三", "四", "五", "六", "七", "八", "九", "十"};
        for (int i = 0; i < chineseNumbers.length; i++) {
            if (input.contains("第" + chineseNumbers[i] + "个")) {
                map.put("index", String.valueOf(i + 1));
                return map;
            }
        }
        // 先把「10天后」这类天数说法剔除，避免把天数误当成计划序号
        String withoutDates = input.replaceAll("\\d+\\s*(天|周|个?月)(内|后)?", "");
        Matcher matcher = Pattern.compile("\\d+").matcher(withoutDates);
        if (matcher.find()) {
            map.put("index", matcher.group());
            return map;
        }
        String keyword = planKeyword(input);
        if (keyword.isEmpty()) {
            map.put("all", "true");
        } else {
            map.put("keyword", keyword);
        }
        return map;
    }

    private static String planKeyword(String input) {
        String text = input.replaceAll(
                "(删除|删掉|删去|去掉|移除|取消|清空|清除|帮我|请|把|的|这个|那个|一条|第|个)", "");
        text = text.replaceAll("(学习)?计划", "");
        text = text.replaceAll("\\d+\\s*(天|周|个?月)(内|后)?", "");
        text = text.replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", "");
        text = text.replaceAll("[，,。;；!！?？、\\s]+", "");
        return text.trim();
    }

    private static Map<String, Object> arguments(String key, String value) {
        Map<String, Object> map = Json.obj();
        map.put(key, value);
        return map;
    }

    /** 从句子里提取计划参数：目标、截止日期与知识点。 */
    private static Map<String, Object> planArguments(String input) {
        Map<String, Object> map = Json.obj();
        map.put("goal", extractGoal(input));
        map.put("deadline", extractDeadline(input));
        String topics = extractTopics(input);
        if (!topics.isEmpty()) {
            map.put("topics", topics);
        }
        return map;
    }

    private static Map<String, Object> taskArguments(String input) {
        Map<String, Object> map = Json.obj();
        map.put("title", extractGoal(input));
        map.put("deadline", extractDeadline(input));
        return map;
    }

    private static Map<String, Object> courseArguments(String input) {
        Map<String, Object> map = Json.obj();
        map.put("name", extractCourseName(input));
        map.put("dayOfWeek", String.valueOf(extractDayOfWeek(input)));
        // 除非用户特别说明给出明确时间段，否则「第一二节」按学校 12 节时间表换算
        ClassSchedule.Span span = ClassSchedule.parse(input);
        if (!ClassSchedule.hasExplicitTime(input) && span != null) {
            map.put("startTime", span.start());
            map.put("endTime", span.end());
        } else {
            map.put("startTime", extractTime(input, "08:00"));
            map.put("endTime", extractEndTime(input));
        }
        String location = extractLocation(input);
        if (!location.isEmpty()) {
            map.put("location", location);
        }
        return map;
    }

    /** 「在 A301」「地点 B205」「教室 C301」都能带出上课地点。 */
    private static String extractLocation(String input) {
        Matcher place = Pattern.compile("(?:地点|教室)\\s*(?:在|是)?\\s*([A-Za-z0-9\\u4e00-\\u9fa5-]{1,12})")
                .matcher(input);
        if (!place.find()) {
            place = Pattern.compile("[，,。;；\\s]在\\s*([A-Za-z0-9][A-Za-z0-9\\u4e00-\\u9fa5-]{0,11})")
                    .matcher(input);
        }
        if (!place.find()) {
            return "";
        }
        String value = place.group(1).replaceAll("(上课|上课的|上课地点|有课)$", "").trim();
        return value.isEmpty() || value.contains("什么") ? "" : value;
    }

    private static boolean isPlanItemMutation(String input) {
        if (!input.contains("今天") && !input.contains("今日")) {
            return false;
        }
        boolean adjust = input.contains("顺延") || input.contains("推迟")
                || input.contains("改到明天") || input.contains("改成") || input.contains("改为")
                || input.contains("做完了") || input.contains("完成了") || input.contains("标记完成")
                || input.contains("勾上");
        return adjust && (input.contains("计划") || input.contains("学习项")
                || input.contains("安排") || input.contains("任务"));
    }

    private static ToolCall planItemMutationCall(String input) {
        Map<String, Object> map = Json.obj();
        map.put("date", LocalDate.now().format(FORMATTER));
        if (input.contains("顺延") || input.contains("推迟") || input.contains("改到明天")) {
            map.put("action", "postpone");
        } else if (input.contains("改成") || input.contains("改为")) {
            map.put("action", "content");
            Matcher rename = Pattern.compile("(?:改成|改为)\\s*([^\\s，,。]+)").matcher(input);
            map.put("content", rename.find() ? rename.group(1) : "自主复习");
        } else {
            map.put("action", "done");
        }
        return new ToolCall(null, "update_plan_item", Json.write(map));
    }

    private static String extractGoal(String input) {
        String text = input.replaceAll("^(帮我|请|麻烦)?(制定|做个|安排|加个|添加|记一下|提醒我)?(个|一条|一份)?", "");
        text = text.replaceAll("(计划|任务|待办)", "");
        // 去掉日期与知识点部分，只保留真正的目标描述
        text = text.replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", "");
        text = text.replaceAll("\\d+\\s*(天|周|个?月)(内|后)?", "");
        text = text.replaceAll("(下下|下|本|这)?(周|星期|礼拜)[一二三四五六日天1-7]", "");
        text = text.replaceAll("(今天|明天|后天)", "");
        text = text.replaceAll("包括.*$", "");
        // 去掉“下周三前要交”这类写法残留的前缀
        text = text.replaceAll("^[前还得需要]+", "");
        text = text.replaceAll("[,，。;；\\s]+$", "").replaceAll("^[,，。;；\\s]+", "");
        // 去掉清理后残留的助词，让目标读起来完整通顺
        text = text.replaceAll("的[，,]", "，").replaceAll("，考试", "，准备考试");
        text = text.replaceAll("[，,]+$", "").replaceAll("的+$", "").trim();
        return text.isEmpty() ? "未命名目标" : text;
    }

    /** 复用计划生成器的日期解析，保证对话与工具对日期的理解一致。 */
    private static String extractDeadline(String input) {
        LocalDate parsed = com.team.studymate.planner.PlanGenerator.parseDeadline(input);
        if (parsed != null) {
            return parsed.format(FORMATTER);
        }
        // 识别不出时默认给一周，避免生成无法执行的计划
        return LocalDate.now().plusDays(7).format(FORMATTER);
    }

    private static String normalizeDate(String raw) {
        String[] parts = raw.split("-");
        return String.format("%s-%02d-%02d", parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
    }

    private static String extractTopics(String input) {
        int index = input.indexOf("包括");
        if (index < 0) {
            return "";
        }
        return input.substring(index + 2).trim();
    }

    private static final String[] KNOWN_COURSES = {"数据结构", "离散数学", "编译原理", "操作系统",
            "计算机网络", "数据库", "算法", "高数", "线性代数", "概率论", "软件工程"};

    private static boolean mentionsCourse(String input) {
        for (String name : KNOWN_COURSES) {
            if (input.contains(name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasTimeHint(String input) {
        return ClassSchedule.hasExplicitTime(input) || input.contains("上午")
                || input.contains("下午") || input.contains("晚上")
                || ClassSchedule.mentions(input);
    }

    private static String extractCourseName(String input) {
        for (String name : KNOWN_COURSES) {
            if (input.contains(name)) {
                return name;
            }
        }
        return "新课程";
    }

    private static int extractDayOfWeek(String input) {
        String[] names = {"周一", "周二", "周三", "周四", "周五", "周六", "周日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"};
        for (int i = 0; i < names.length; i++) {
            if (input.contains(names[i])) {
                return i % 7 + 1;
            }
        }
        return LocalDate.now().getDayOfWeek().getValue();
    }

    private static String extractTime(String input, String fallback) {
        Matcher matcher = Pattern.compile("(\\d{1,2}):(\\d{2})").matcher(input);
        if (matcher.find()) {
            return String.format("%02d:%s", Integer.parseInt(matcher.group(1)), matcher.group(2));
        }
        return fallback;
    }

    private static String extractEndTime(String input) {
        Matcher matcher = Pattern.compile("(\\d{1,2}):(\\d{2})\\s*[-~到]\\s*(\\d{1,2}):(\\d{2})").matcher(input);
        if (matcher.find()) {
            return String.format("%02d:%s", Integer.parseInt(matcher.group(3)), matcher.group(4));
        }
        return "09:40";
    }

    private static String firstKeyword(String input) {
        Matcher matcher = Pattern.compile("\\d+").matcher(input);
        if (matcher.find()) {
            return matcher.group();
        }
        return extractGoal(input);
    }
}
