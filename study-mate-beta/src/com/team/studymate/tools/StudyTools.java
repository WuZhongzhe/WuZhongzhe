package com.team.studymate.tools;

import com.team.studymate.model.Course;
import com.team.studymate.model.Task;
import com.team.studymate.planner.PlanGenerator;
import com.team.studymate.store.StudyData;
import com.team.studymate.util.ClassSchedule;
import com.team.studymate.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 学习助手的业务工具集合：课程表、任务 DDL、学习计划、今日概览与报告导出。
 * 每个工具以 JSON Schema 描述入参，供大模型做 function calling，也供 MCP 客户端调用。
 */
public class StudyTools {

    private final StudyData data;
    private final Path workspace;

    public StudyTools(StudyData data, Path workspace) {
        this.data = data;
        this.workspace = workspace;
    }

    public List<Tool> tools() {
        return Arrays.asList(new AddCourse(), new ListCourses(), new UpdateCourse(),
                new RemoveCourse(), new AddTask(), new ListTasks(),
                new CompleteTask(), new RemoveTask(), new CreatePlan(), new ListPlans(),
                new RemovePlan(), new FinishPlanItem(), new UpdatePlanItem(),
                new TodayOverview(), new ExportReport());
    }

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static String require(Map<String, Object> arguments, String key) {
        String value = Json.text(arguments, key);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("缺少必要参数：" + key);
        }
        return value.trim();
    }

    /** 添加课程到课表。 */
    public class AddCourse implements Tool {

        @Override
        public String name() {
            return "add_course";
        }

        @Override
        public String description() {
            return "添加一门课程到课表，需要课程名、星期几与上课时间。"
                    + "用户说「第一二节」「第 3-4 节」这类节次时，除非已给出明确 HH:mm 时间段，"
                    + "一律按学校 12 节时间表换算：取首节开始、末节结束。" + ClassSchedule.table() + "。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("name", "string", "课程名称，例如 离散数学")
                    .property("dayOfWeek", "string", "星期几，1 表示周一，7 表示周日")
                    .property("startTime", "string", "开始时间，格式 HH:mm")
                    .property("endTime", "string", "结束时间，格式 HH:mm")
                    .property("location", "string", "上课地点，可留空")
                    .property("teacher", "string", "任课教师，可留空")
                    .required("name", "dayOfWeek", "startTime", "endTime")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            Map<String, Object> args = ClassSchedule.normalize(arguments);
            int dayOfWeek = Integer.parseInt(require(args, "dayOfWeek"));
            if (dayOfWeek < 1 || dayOfWeek > 7) {
                return "星期几需要在 1 到 7 之间";
            }
            Course course = new Course(StudyData.newId(), require(args, "name"),
                    Json.text(args, "teacher", ""), dayOfWeek,
                    require(args, "startTime"), require(args, "endTime"),
                    Json.text(args, "location", ""));
            data.addCourse(course);
            return "已添加课程：" + course + "\n" + renderCourses(null);
        }
    }

    /** 查看课表。 */
    public class ListCourses implements Tool {

        @Override
        public String name() {
            return "list_courses";
        }

        @Override
        public String description() {
            return "查看当前课表，可按星期几过滤，不传则显示全部。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("dayOfWeek", "string", "星期几，1 表示周一，留空显示全部")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            return renderCourses(Json.text(arguments, "dayOfWeek"));
        }
    }

    /** 修改已有课程，只更新传入的字段。 */
    public class UpdateCourse implements Tool {

        @Override
        public String name() {
            return "update_course";
        }

        @Override
        public String description() {
            return "修改课表中的一门课程。先用 keyword 按序号或课程名定位，"
                    + "再传入要修改的字段；未传入的字段保持不变。"
                    + "改到第几节时按学校 12 节时间表换算：" + ClassSchedule.table() + "。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("keyword", "string", "课程序号（按课表显示顺序，从 1 开始）或课程名关键字")
                    .property("name", "string", "新的课程名称，可留空")
                    .property("dayOfWeek", "string", "新的星期几，1 表示周一，7 表示周日，可留空")
                    .property("startTime", "string", "新的开始时间，格式 HH:mm，可留空")
                    .property("endTime", "string", "新的结束时间，格式 HH:mm，可留空")
                    .property("location", "string", "新的上课地点，可留空")
                    .property("teacher", "string", "新的任课教师，可留空")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            Map<String, Object> args = ClassSchedule.normalize(arguments);
            Course target = matchCourse(Json.text(args, "keyword", ""));
            if (target == null) {
                return "没有匹配到课程：" + Json.text(args, "keyword", "") + "\n" + renderCourses(null);
            }
            List<String> changes = new ArrayList<>();
            String name = Json.text(args, "name");
            if (name != null && !name.trim().isEmpty()) {
                target.setName(name.trim());
                changes.add("名称改为 " + name.trim());
            }
            String day = Json.text(args, "dayOfWeek");
            if (day != null && !day.trim().isEmpty()) {
                int value;
                try {
                    value = Integer.parseInt(day.trim());
                } catch (NumberFormatException e) {
                    return "星期几需要是 1 到 7 的数字：" + day;
                }
                if (value < 1 || value > 7) {
                    return "星期几需要在 1 到 7 之间：" + value;
                }
                target.setDayOfWeek(value);
                changes.add("星期改为 " + Course.WEEKDAY_NAMES[value - 1]);
            }
            String start = Json.text(args, "startTime");
            if (start != null && !start.trim().isEmpty()) {
                if (!start.trim().matches("\\d{1,2}:\\d{2}")) {
                    return "开始时间格式应为 HH:mm：" + start;
                }
                target.setStartTime(start.trim());
                changes.add("开始时间改为 " + start.trim());
            }
            String end = Json.text(args, "endTime");
            if (end != null && !end.trim().isEmpty()) {
                if (!end.trim().matches("\\d{1,2}:\\d{2}")) {
                    return "结束时间格式应为 HH:mm：" + end;
                }
                target.setEndTime(end.trim());
                changes.add("结束时间改为 " + end.trim());
            }
            String location = Json.text(args, "location");
            if (location != null) {
                target.setLocation(location.trim());
                changes.add("地点改为 " + (location.trim().isEmpty() ? "空" : location.trim()));
            }
            String teacher = Json.text(args, "teacher");
            if (teacher != null) {
                target.setTeacher(teacher.trim());
                changes.add("教师改为 " + (teacher.trim().isEmpty() ? "空" : teacher.trim()));
            }
            if (changes.isEmpty()) {
                return "没有指定要修改的内容。可以改课程名、星期、时间、地点或教师。\n" + renderCourses(null);
            }
            data.saveCourses();
            return "已修改课程「" + target.name() + "」：" + String.join("、", changes)
                    + "\n" + renderCourses(null);
        }
    }

    /** 删除已有课程。 */
    public class RemoveCourse implements Tool {

        @Override
        public String name() {
            return "remove_course";
        }

        @Override
        public String description() {
            return "删除课表中的一门课程，按序号或课程名关键字定位；"
                    + "传 all=true 时清空整张课表。删除后返回剩余课表。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("keyword", "string", "课程序号（按课表显示顺序，从 1 开始）或课程名关键字")
                    .property("all", "string", "填 true 表示清空全部课程")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            if ("true".equalsIgnoreCase(Json.text(arguments, "all", ""))) {
                int count = data.courses().size();
                if (count == 0) {
                    return "课表已经是空的，无需清空。";
                }
                data.clearCourses();
                return "已清空课表，共删除 " + count + " 门课程。";
            }
            String keyword = Json.text(arguments, "keyword", "");
            Course target = matchCourse(keyword);
            if (target == null) {
                return "没有匹配到课程：" + keyword + "\n" + renderCourses(null);
            }
            String name = target.name();
            data.removeCourse(target);
            return "已删除课程：" + name + "\n" + renderCourses(null);
        }
    }

    /** 添加任务或 DDL。 */
    public class AddTask implements Tool {

        @Override
        public String name() {
            return "add_task";
        }

        @Override
        public String description() {
            return "添加一条学习任务或截止事项，需要标题与截止日期。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("title", "string", "任务标题，例如 提交编译原理实验报告")
                    .property("deadline", "string", "截止日期，格式 yyyy-MM-dd")
                    .property("course", "string", "所属课程，可留空")
                    .property("priority", "string", "优先级，3 高 2 中 1 低，默认 1")
                    .required("title", "deadline")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            int priority = 1;
            String raw = Json.text(arguments, "priority");
            if (raw != null && !raw.trim().isEmpty()) {
                priority = Integer.parseInt(raw.trim());
            }
            String deadlineText = require(arguments, "deadline");
            // 统一成 yyyy-MM-dd，用户说“下周三”“10天后”也能正确计算剩余天数
            LocalDate deadline = PlanGenerator.parseDeadline(deadlineText);
            if (deadline == null) {
                return "无法识别截止日期：" + deadlineText + "，请写成 2026-11-20、下周三 或 10天后";
            }
            Task task = new Task(StudyData.newId(), require(arguments, "title"),
                    Json.text(arguments, "course", ""), deadline.format(FORMATTER), priority);
            data.addTask(task);
            return "已添加任务：" + task + "\n" + renderTasks(false);
        }
    }

    /** 查看任务列表。 */
    public class ListTasks implements Tool {

        @Override
        public String name() {
            return "list_tasks";
        }

        @Override
        public String description() {
            return "查看任务与 DDL 清单，默认只看未完成，可指定显示全部。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("showDone", "string", "是否显示已完成，填 true 显示，默认不显示")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            return renderTasks("true".equalsIgnoreCase(Json.text(arguments, "showDone", "")));
        }
    }

    /** 完成任务。 */
    public class CompleteTask implements Tool {

        @Override
        public String name() {
            return "complete_task";
        }

        @Override
        public String description() {
            return "把某条任务标记为已完成，可按序号或标题关键字匹配。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("keyword", "string", "任务序号（从 1 开始）或标题关键字")
                    .required("keyword")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            Task target = matchTask(require(arguments, "keyword"));
            if (target == null) {
                return "没有匹配到任务：" + Json.text(arguments, "keyword");
            }
            target.setDone(true);
            data.saveTasks();
            return "已完成：" + target.title() + "\n" + renderTasks(false);
        }
    }

    /** 删除任务。 */
    public class RemoveTask implements Tool {

        @Override
        public String name() {
            return "remove_task";
        }

        @Override
        public String description() {
            return "删除某条任务，按序号或标题关键字匹配。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("keyword", "string", "任务序号（从 1 开始）或标题关键字")
                    .required("keyword")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            Task target = matchTask(require(arguments, "keyword"));
            if (target == null) {
                return "没有匹配到任务：" + Json.text(arguments, "keyword");
            }
            data.removeTask(target);
            return "已删除：" + target.title() + "\n" + renderTasks(false);
        }
    }

    /** 自然语言建计划并自动拆解（核心功能）。 */
    public class CreatePlan implements Tool {

        @Override
        public String name() {
            return "create_plan";
        }

        @Override
        public String description() {
            return "根据一句自然语言目标自动生成逐日学习计划：按距截止日的天数均分知识点，"
                    + "穿插间隔复习，最后一天留作总复习与自测。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("goal", "string", "学习目标，例如 复习离散数学准备期末考")
                    .property("deadline", "string", "截止日期，支持 2026-11-20、10天后、明天 等写法")
                    .property("course", "string", "关联课程，可留空")
                    .property("topics", "string", "知识点清单，逗号分隔，可留空")
                    .property("dailyMinutes", "string", "每天学习时长（分钟），默认 90")
                    .required("goal", "deadline")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            int minutes = 0;
            String raw = Json.text(arguments, "dailyMinutes");
            if (raw != null && !raw.trim().isEmpty()) {
                minutes = Integer.parseInt(raw.trim());
            }
            com.team.studymate.model.StudyPlan plan = PlanGenerator.generate(
                    require(arguments, "goal"), Json.text(arguments, "course", ""),
                    require(arguments, "deadline"), Json.text(arguments, "topics", ""), minutes);
            data.addPlan(plan);
            return "已生成学习计划（共 " + plan.items().size() + " 天，每天约 "
                    + plan.dailyMinutes() + " 分钟）：\n" + renderPlan(plan);
        }
    }

    /** 查看已有计划。 */
    public class ListPlans implements Tool {

        @Override
        public String name() {
            return "list_plans";
        }

        @Override
        public String description() {
            return "查看已生成的学习计划及其完成进度，不传编号时列出全部计划的概要。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("index", "string", "计划序号（从 1 开始），留空列出概要")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            List<com.team.studymate.model.StudyPlan> plans = data.plans();
            if (plans.isEmpty()) {
                return "当前没有学习计划，可以先说「帮我制定一个复习计划」。";
            }
            String raw = Json.text(arguments, "index");
            if (raw != null && !raw.trim().isEmpty()) {
                int index = Integer.parseInt(raw.trim()) - 1;
                if (index < 0 || index >= plans.size()) {
                    return "计划序号超出范围，当前共有 " + plans.size() + " 个计划";
                }
                return renderPlan(plans.get(index));
            }
            StringBuilder sb = new StringBuilder("共有 " + plans.size() + " 个计划：\n");
            for (int i = 0; i < plans.size(); i++) {
                com.team.studymate.model.StudyPlan plan = plans.get(i);
                sb.append(i + 1).append(". ").append(plan.goal())
                        .append("（").append(plan.startDate()).append(" ~ ").append(plan.endDate())
                        .append("，进度 ").append(plan.progress()).append("%）\n");
            }
            return sb.toString().trim();
        }
    }

    /** 删除已有计划，支持按序号、按目标关键字或一次清空。 */
    public class RemovePlan implements Tool {

        @Override
        public String name() {
            return "remove_plan";
        }

        @Override
        public String description() {
            return "删除学习计划。可按计划序号、目标关键字指定要删的计划，"
                    + "传 all=true 时清空全部计划。删除后会返回剩余计划概要。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("index", "string", "计划序号（从 1 开始），与 list_plans 列出的序号一致")
                    .property("keyword", "string", "计划目标中的关键字，例如 离散数学")
                    .property("all", "string", "填 true 表示删除全部计划")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            List<com.team.studymate.model.StudyPlan> plans = data.plans();
            if (plans.isEmpty()) {
                return "当前没有学习计划，无需删除。";
            }
            if ("true".equalsIgnoreCase(Json.text(arguments, "all", ""))) {
                int count = plans.size();
                data.clearPlans();
                return "已删除全部 " + count + " 个学习计划。\n当前没有学习计划。";
            }
            String indexText = Json.text(arguments, "index", "");
            String keyword = Json.text(arguments, "keyword", "");
            com.team.studymate.model.StudyPlan target = null;
            if (!indexText.trim().isEmpty()) {
                int index;
                try {
                    index = Integer.parseInt(indexText.trim()) - 1;
                } catch (NumberFormatException e) {
                    return "计划序号需要是数字：" + indexText;
                }
                if (index < 0 || index >= plans.size()) {
                    return "计划序号超出范围，当前共有 " + plans.size() + " 个计划";
                }
                target = plans.get(index);
            } else if (!keyword.trim().isEmpty()) {
                for (com.team.studymate.model.StudyPlan plan : plans) {
                    if (plan.goal() != null && plan.goal().contains(keyword.trim())) {
                        target = plan;
                        break;
                    }
                }
                if (target == null) {
                    return "没有匹配到计划：" + keyword.trim() + "\n" + renderPlanSummaries();
                }
            } else {
                return "请指定要删除的计划序号或名称，或者说「清空所有计划」。\n" + renderPlanSummaries();
            }
            String goal = target.goal();
            data.removePlan(target);
            return "已删除计划：" + goal + "\n" + renderPlanSummaries();
        }
    }

    /** 勾选计划中某一天的学习项。 */
    public class FinishPlanItem implements Tool {

        @Override
        public String name() {
            return "finish_plan_item";
        }

        @Override
        public String description() {
            return "把某个计划中指定日期的学习项标记为已完成。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("date", "string", "日期，格式 yyyy-MM-dd")
                    .property("index", "string", "计划序号，默认第 1 个计划")
                    .required("date")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            List<com.team.studymate.model.StudyPlan> plans = data.plans();
            if (plans.isEmpty()) {
                return "当前没有学习计划";
            }
            int index = 0;
            String raw = Json.text(arguments, "index");
            if (raw != null && !raw.trim().isEmpty()) {
                index = Integer.parseInt(raw.trim()) - 1;
            }
            if (index < 0 || index >= plans.size()) {
                return "计划序号超出范围";
            }
            com.team.studymate.model.StudyPlan plan = plans.get(index);
            String date = require(arguments, "date");
            for (com.team.studymate.model.StudyPlan.PlanItem item : plan.items()) {
                if (item.date().equals(date)) {
                    item.setDone(true);
                    data.savePlans();
                    return "已完成 " + date + " 的学习项，当前进度 " + plan.progress() + "%";
                }
            }
            return "计划中没有 " + date + " 这一天的安排";
        }
    }

    /** 调整某天的学习项：标记完成、整体顺延或改写内容。 */
    public class UpdatePlanItem implements Tool {

        @Override
        public String name() {
            return "update_plan_item";
        }

        @Override
        public String description() {
            return "调整学习计划里的某一天。action 取 done、undo、postpone 或 content；"
                    + "postpone 会把当天及之后的安排整体后移一天。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("date", "string", "要调整的学习项日期，格式 yyyy-MM-dd，默认今天")
                    .property("action", "string", "done / undo / postpone / content")
                    .property("content", "string", "action=content 时新的学习内容")
                    .property("index", "string", "计划序号，默认第 1 个计划")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            List<com.team.studymate.model.StudyPlan> plans = data.plans();
            if (plans.isEmpty()) {
                return "当前没有学习计划，先在对话里说一句复习目标即可生成。";
            }
            int planIndex = 0;
            String rawIndex = Json.text(arguments, "index");
            if (rawIndex != null && !rawIndex.trim().isEmpty()) {
                try {
                    planIndex = Integer.parseInt(rawIndex.trim()) - 1;
                } catch (NumberFormatException ignored) {
                    planIndex = 0;
                }
            }
            if (planIndex < 0 || planIndex >= plans.size()) {
                return "计划序号超出范围，当前共 " + plans.size() + " 个计划";
            }
            com.team.studymate.model.StudyPlan plan = plans.get(planIndex);
            String date = Json.text(arguments, "date", "");
            if (date == null || date.trim().isEmpty()) {
                date = java.time.LocalDate.now().toString();
            }
            int found = -1;
            for (int i = 0; i < plan.items().size(); i++) {
                if (date.equals(plan.items().get(i).date())) {
                    found = i;
                    break;
                }
            }
            if (found < 0) {
                return "计划中没有 " + date + " 这一天的安排";
            }
            String action = Json.text(arguments, "action", "done");
            String message;
            if ("postpone".equals(action)) {
                for (int i = found; i < plan.items().size(); i++) {
                    com.team.studymate.model.StudyPlan.PlanItem item = plan.items().get(i);
                    item.setDate(nextDay(item.date()));
                }
                message = "已把 " + date + " 及之后的 " + (plan.items().size() - found) + " 天安排整体顺延一天";
            } else if ("content".equals(action)) {
                String content = Json.text(arguments, "content", "");
                if (content == null || content.trim().isEmpty()) {
                    return "请给出新的学习内容";
                }
                plan.items().get(found).setContent(content.trim());
                message = "已把 " + date + " 的内容改成「" + content.trim() + "」";
            } else if ("undo".equals(action)) {
                plan.items().get(found).setDone(false);
                message = "已取消 " + date + " 的完成标记";
            } else {
                plan.items().get(found).setDone(true);
                message = "已把 " + date + " 的学习项标记为完成";
            }
            data.savePlans();
            return message + "，当前进度 " + plan.progress() + "%";
        }

        private String nextDay(String date) {
            try {
                return java.time.LocalDate.parse(date).plusDays(1).toString();
            } catch (Exception e) {
                return date;
            }
        }
    }

    /** 今日概览：课程 + 临近 DDL + 今日计划项。 */
    public class TodayOverview implements Tool {

        @Override
        public String name() {
            return "today_overview";
        }

        @Override
        public String description() {
            return "汇总今天要上的课、临近的截止事项和今天应完成的学习计划项，用于给出当日安排建议。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create().build();
        }

        @Override
        public String execute(Map<String, Object> arguments) {
            return renderOverview();
        }
    }

    /** 导出学习报告为 Markdown 文件。 */
    public class ExportReport implements Tool {

        @Override
        public String name() {
            return "export_report";
        }

        @Override
        public String description() {
            return "把当前课表、任务清单与学习计划汇总成一份 Markdown 报告，保存到工作区。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Schema.create()
                    .property("filename", "string", "报告文件名，默认 study-report.md")
                    .build();
        }

        @Override
        public String execute(Map<String, Object> arguments) throws IOException {
            String filename = Json.text(arguments, "filename", "study-report.md");
            if (!filename.endsWith(".md")) {
                filename += ".md";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("# 学习报告\n\n生成时间：")
                    .append(java.time.LocalDateTime.now()
                            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
                    .append("\n\n## 课表\n\n").append(renderCourses(null)).append("\n\n")
                    .append("## 任务清单\n\n").append(renderTasks(false)).append("\n\n");
            List<com.team.studymate.model.StudyPlan> plans = data.plans();
            sb.append("## 学习计划\n\n");
            if (plans.isEmpty()) {
                sb.append("暂无计划\n");
            } else {
                for (com.team.studymate.model.StudyPlan plan : plans) {
                    sb.append(renderPlan(plan)).append("\n\n");
                }
            }
            Path target = workspace.resolve(filename).normalize();
            if (!target.startsWith(workspace)) {
                throw new IllegalArgumentException("不允许写入工作区之外的路径");
            }
            Files.write(target, sb.toString().getBytes(StandardCharsets.UTF_8));
            return "报告已导出到 " + workspace.relativize(target) + "（" + Files.size(target) + " 字节）";
        }
    }

    /** 按课表显示顺序定位课程：先星期后时间，与 list_courses 列出的顺序一致。 */
    private Course matchCourse(String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return null;
        }
        String key = keyword.trim();
        List<Course> courses = new ArrayList<>(data.courses());
        courses.sort(Comparator.comparingInt(Course::dayOfWeek).thenComparing(Course::startTime));
        try {
            int index = Integer.parseInt(key) - 1;
            return index >= 0 && index < courses.size() ? courses.get(index) : null;
        } catch (NumberFormatException ignored) {
            // 不是序号时按课程名关键字匹配
        }
        for (Course course : courses) {
            if (course.name() != null && course.name().contains(key)) {
                return course;
            }
        }
        return null;
    }

    private Task matchTask(String keyword) {
        List<Task> tasks = data.tasks();
        try {
            int index = Integer.parseInt(keyword.trim()) - 1;
            if (index >= 0 && index < tasks.size()) {
                return tasks.get(index);
            }
        } catch (NumberFormatException ignored) {
            // 不是序号时退化为关键字匹配
        }
        for (Task task : tasks) {
            if (task.title().contains(keyword)) {
                return task;
            }
        }
        return null;
    }

    private String renderCourses(String dayOfWeek) {
        List<Course> courses = data.courses();
        if (courses.isEmpty()) {
            return "课表还是空的，可以先说「周三上午有数据结构」来添加课程。";
        }
        List<Course> filtered = new ArrayList<>(courses);
        if (dayOfWeek != null && !dayOfWeek.trim().isEmpty()) {
            int target = Integer.parseInt(dayOfWeek.trim());
            filtered = filtered.stream().filter(c -> c.dayOfWeek() == target).collect(Collectors.toList());
        }
        filtered.sort(Comparator.comparingInt(Course::dayOfWeek).thenComparing(Course::startTime));
        if (filtered.isEmpty()) {
            return "该星期没有安排课程";
        }
        StringBuilder sb = new StringBuilder();
        for (Course course : filtered) {
            sb.append(course).append("\n");
        }
        return sb.toString().trim();
    }

    private String renderTasks(boolean showDone) {
        List<Task> tasks = data.tasks();
        List<Task> visible = tasks.stream()
                .filter(t -> showDone || !t.done())
                .sorted(Comparator.comparing(t -> t.deadline() == null ? "9999" : t.deadline()))
                .collect(Collectors.toList());
        if (visible.isEmpty()) {
            return showDone ? "还没有任何任务" : "没有未完成的任务，很棒";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < visible.size(); i++) {
            sb.append(i + 1).append(". ").append(visible.get(i)).append("\n");
        }
        return sb.toString().trim();
    }

    private String renderPlan(com.team.studymate.model.StudyPlan plan) {
        StringBuilder sb = new StringBuilder();
        sb.append("目标：").append(plan.goal())
                .append("（").append(plan.startDate()).append(" ~ ").append(plan.endDate())
                .append("，进度 ").append(plan.progress()).append("%）\n");
        for (com.team.studymate.model.StudyPlan.PlanItem item : plan.items()) {
            sb.append("  ").append(item).append("\n");
        }
        return sb.toString().trim();
    }

    /** 计划概要清单，删除计划后用于确认当前还剩什么。 */
    private String renderPlanSummaries() {
        List<com.team.studymate.model.StudyPlan> plans = data.plans();
        if (plans.isEmpty()) {
            return "当前没有学习计划。";
        }
        StringBuilder sb = new StringBuilder("当前共有 " + plans.size() + " 个计划：\n");
        for (int i = 0; i < plans.size(); i++) {
            com.team.studymate.model.StudyPlan plan = plans.get(i);
            sb.append(i + 1).append(". ").append(plan.goal())
                    .append("（").append(plan.startDate()).append(" ~ ").append(plan.endDate())
                    .append("，进度 ").append(plan.progress()).append("%）\n");
        }
        return sb.toString().trim();
    }

    private String renderOverview() {
        StringBuilder sb = new StringBuilder();
        LocalDate today = LocalDate.now();
        int todayIndex = today.getDayOfWeek().getValue();
        List<Course> todayCourses = data.courses().stream()
                .filter(c -> c.dayOfWeek() == todayIndex)
                .sorted(Comparator.comparing(Course::startTime))
                .collect(Collectors.toList());
        sb.append("今天是 ").append(today.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")))
                .append(" ").append(Course.WEEKDAY_NAMES[todayIndex - 1]).append("\n");
        sb.append("今日课程：");
        if (todayCourses.isEmpty()) {
            sb.append("无\n");
        } else {
            sb.append("\n");
            for (Course course : todayCourses) {
                sb.append("  ").append(course.startTime()).append("-").append(course.endTime())
                        .append(" ").append(course.name())
                        .append(course.location() == null || course.location().isEmpty() ? "" : " @" + course.location())
                        .append("\n");
            }
        }
        List<Task> urgent = data.tasks().stream()
                .filter(t -> !t.done())
                .filter(t -> t.daysLeft() != null && t.daysLeft() <= 3)
                .sorted(Comparator.comparing(Task::daysLeft))
                .collect(Collectors.toList());
        sb.append("临近截止（3 天内）：");
        if (urgent.isEmpty()) {
            sb.append("无\n");
        } else {
            sb.append("\n");
            for (Task task : urgent) {
                sb.append("  ").append(task.title()).append(" 截止 ").append(task.deadline())
                        .append(task.daysLeft() < 0 ? "（已逾期）" : "（还剩 " + task.daysLeft() + " 天）").append("\n");
            }
        }
        List<String> todayItems = new ArrayList<>();
        String todayText = today.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        for (com.team.studymate.model.StudyPlan plan : data.plans()) {
            for (com.team.studymate.model.StudyPlan.PlanItem item : plan.items()) {
                if (item.date().equals(todayText)) {
                    todayItems.add(plan.goal() + "：" + item.content() + "（" + item.minutes() + " 分钟）");
                }
            }
        }
        sb.append("今日计划项：");
        if (todayItems.isEmpty()) {
            sb.append("无\n");
        } else {
            sb.append("\n");
            for (String item : todayItems) {
                sb.append("  ").append(item).append("\n");
            }
        }
        return sb.toString().trim();
    }
}
