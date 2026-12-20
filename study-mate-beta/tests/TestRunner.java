package com.team.studymate.tests;

import com.team.studymate.core.ConversationStore;
import com.team.studymate.core.TitleGenerator;
import com.team.studymate.llm.ChatMessage;
import com.team.studymate.llm.LlmResponse;
import com.team.studymate.llm.RuleBasedLlmClient;
import com.team.studymate.mcp.McpServer;
import com.team.studymate.model.Course;
import com.team.studymate.model.StudyPlan;
import com.team.studymate.planner.PlanGenerator;
import com.team.studymate.store.Database;
import com.team.studymate.store.StudyData;
import com.team.studymate.util.ClassSchedule;
import com.team.studymate.util.Json;
import com.team.studymate.tools.StudyTools;
import com.team.studymate.tools.Tool;
import com.team.studymate.tools.ToolRegistry;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 关键模块自动化测试。只依赖 Java 标准库与项目自身代码，不引入 JUnit。
 * 运行方式：tests/run-tests.bat 或 tests/run-tests.sh
 */
public final class TestRunner {

    private static int passed = 0;
    private static int failed = 0;
    private static int index = 0;

    public static void main(String[] args) throws Exception {
        System.out.println("============================================================");
        System.out.println("  学伴 StudyMate · beta 关键模块自动化测试");
        System.out.println("  Java " + System.getProperty("java.version")
                + "   " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        System.out.println("============================================================");

        Path dbPath = Paths.get(System.getProperty("java.io.tmpdir"), "studymate-beta-test.db");
        Files.deleteIfExists(dbPath);
        Path workspace = Files.createTempDirectory("studymate-beta-test-");

        Database db = new Database(workspace, dbPath);
        db.setUser(Database.GUEST);
        StudyData data = new StudyData(db);
        ToolRegistry registry = new ToolRegistry();
        for (Tool tool : new StudyTools(data, workspace).tools()) {
            registry.register(tool);
        }
        RuleBasedLlmClient llm = new RuleBasedLlmClient();
        List<Object> noTools = new ArrayList<>();

        // ---------- 关系模式与账户 ----------
        List<String> tables = db.tables();
        boolean allTables = tables.containsAll(Arrays.asList("users", "sessions", "courses", "tasks",
                "plans", "plan_items", "conversations", "messages", "tool_traces"));
        check("关系模式落地 9 张表", allTables && tables.size() == 9, String.join(", ", tables));
        check("默认访客账户存在", db.userId() > 0, "guest id=" + db.userId());
        check("注册账户成功", db.register("同学甲", "1234"), "");
        check("注册账户成功（第二个）", db.register("同学乙", "5678"), "");
        check("重复用户名被拒绝", !db.register("同学甲", "9999"), "");
        check("错误密码被拒绝", db.authenticate("同学甲", "wrong") == null, "");
        check("正确密码可登录", "同学甲".equals(db.authenticate("同学甲", "1234")), "");
        String token = db.issueToken("同学甲");
        check("登录凭证可解析出账户", "同学甲".equals(db.userForToken(token)), token.substring(0, 8) + "…");

        // ---------- 数据隔离 ----------
        db.setUser("同学甲");
        data.addCourse(new Course("c1", "数据结构", "王老师", 3, "08:00", "09:40", "A301"));
        int countA = data.courses().size();
        db.setUser("同学乙");
        int countB = data.courses().size();
        check("账户隔离：甲的课程数 1、乙为 0", countA == 1 && countB == 0, "甲=" + countA + " 乙=" + countB);

        // ---------- 课程修改与地点解析 ----------
        db.setUser("同学甲");
        Course course = data.courses().get(0);
        course.setLocation("B301");
        data.saveCourses();
        check("课程修改写回数据库", data.courses().get(0).location().equals("B301"),
                data.courses().get(0).location());
        LlmResponse addCourse = llm.chat(
                Arrays.asList(ChatMessage.user("周三上午 08:00-09:40 有数据结构，在 A301")), noTools);
        String courseArgs = addCourse.hasToolCalls()
                ? addCourse.toolCalls().get(0).arguments() : "";
        check("离线规则解析出上课地点", courseArgs.contains("A301"), courseArgs);

        // ---------- 日期解析与计划拆解 ----------
        LocalDate today = LocalDate.now();
        check("绝对日期解析", LocalDate.parse("2026-12-20")
                .equals(PlanGenerator.parseDeadline("2026-12-20")), "");
        check("相对天数解析", today.plusDays(10).equals(PlanGenerator.parseDeadline("10天后")), "");
        check("明天解析", today.plusDays(1).equals(PlanGenerator.parseDeadline("明天")), "");
        StudyPlan plan = PlanGenerator.generate("复习离散数学", "离散数学", "10天后",
                "命题逻辑、图论、组合数学", 60);
        check("计划按天均分 11 天", plan.items().size() == 11, "共 " + plan.items().size() + " 天");
        check("计划首日为今天", today.toString().equals(plan.items().get(0).date()),
                plan.items().get(0).date());
        check("知识点被拆进学习项", plan.items().stream()
                .anyMatch(item -> item.content().contains("命题逻辑")), "");

        // ---------- 计划项手动完成、顺延与改内容 ----------
        data.addPlan(plan);
        String doneResult = registry.execute("update_plan_item",
                "{\"date\":\"" + today + "\",\"action\":\"done\"}");
        check("今日项可标记完成", data.plans().get(0).items().get(0).done(), doneResult);
        registry.execute("update_plan_item", "{\"date\":\"" + today + "\",\"action\":\"undo\"}");
        check("可取消完成标记", !data.plans().get(0).items().get(0).done(), "");
        registry.execute("update_plan_item", "{\"date\":\"" + today + "\",\"action\":\"postpone\"}");
        String nextDay = today.plusDays(1).toString();
        check("顺延后日期整体后移", nextDay.equals(data.plans().get(0).items().get(0).date()),
                data.plans().get(0).items().get(0).date());
        registry.execute("update_plan_item", "{\"date\":\"" + nextDay
                + "\",\"action\":\"content\",\"content\":\"刷真题\"}");
        check("学习项内容可改写", data.plans().get(0).items().get(0).content().contains("刷真题"), "");
        LlmResponse postpone = llm.chat(
                Arrays.asList(ChatMessage.user("顺延今天的学习项")), noTools);
        check("对话里的顺延命中新工具", postpone.hasToolCalls()
                && "update_plan_item".equals(postpone.toolCalls().get(0).name()), "");
        LlmResponse clearPlan = llm.chat(
                Arrays.asList(ChatMessage.user("清除计划")), noTools);
        check("清除计划不会被课程分支抢走", clearPlan.hasToolCalls()
                && "remove_plan".equals(clearPlan.toolCalls().get(0).name()), "");

        // ---------- 会话名、消息、轨迹与搜索 ----------
        ConversationStore store = new ConversationStore(20, db);
        String conversationId = "testconv01";
        store.nameIfNew(conversationId, "帮我制定复习离散数学的计划，10天后考试");
        check("会话名自动生成且可读", store.title(conversationId).contains("离散数学"),
                store.title(conversationId));
        check("会话名不是随机 ID", !store.title(conversationId).contains(conversationId), "");
        store.append(conversationId, ChatMessage.user("帮我安排复习"),
                ChatMessage.assistant("已生成 11 天计划"));
        store.appendTrace(conversationId, Arrays.asList("调用 create_plan 参数 {} → 已生成学习计划"));
        check("消息完整落盘", store.fullMessages(conversationId).size() == 2,
                "共 " + store.fullMessages(conversationId).size() + " 条");
        check("工具轨迹落盘", store.traces(conversationId).size() == 1, "");
        check("会话搜索命中正文", store.search("复习").stream()
                .anyMatch(row -> conversationId.equals(String.valueOf(row.get("id")))), "");
        check("标题生成覆盖多种意图", TitleGenerator.from("下周三前要交编译原理实验报告").contains("任务")
                && TitleGenerator.from("把学习情况导出成报告").contains("学习报告"), "");

        // ---------- 异常兜底与路径越权 ----------
        String missing = registry.execute("no_such_tool", "{}");
        check("未知工具不抛异常", missing.startsWith("错误"), missing);
        String illegal = registry.execute("export_report", "{\"filename\":\"../evil.txt\"}");
        check("路径越权被拒绝", illegal.contains("不允许写入工作区之外的路径"), illegal);

        // ---------- MCP 与重启持久化 ----------
        McpServer mcp = new McpServer(registry, "study-mate", "1.1.0-beta");
        String listing = mcp.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}");
        check("MCP 工具清单含新工具", listing != null && listing.contains("update_plan_item"), "");
        Database reopened = new Database(workspace, dbPath);
        reopened.setUser("同学甲");
        StudyData reloaded = new StudyData(reopened);
        check("重启后课程仍在", reloaded.courses().size() == 1,
                "共 " + reloaded.courses().size() + " 门");
        check("重启后计划与改写内容仍在", reloaded.plans().size() == 1
                && reloaded.plans().get(0).items().get(0).content().contains("刷真题"), "");
        ConversationStore reopenedStore = new ConversationStore(20, reopened);
        check("重启后会话标题仍在", reopenedStore.title(conversationId).contains("离散数学"), "");
        check("重启后工具轨迹仍在", reopenedStore.traces(conversationId).size() == 1, "");
        check("重启后登录凭证仍有效", "同学甲".equals(reopened.userForToken(token)), "");

        // ---------- 12 节时间表换算（独立实例，不影响上面的计数） ----------
        Path db2Path = Paths.get(System.getProperty("java.io.tmpdir"), "studymate-period-test.db");
        Files.deleteIfExists(db2Path);
        Database db2 = new Database(workspace, db2Path);
        db2.setUser(Database.GUEST);
        StudyData data2 = new StudyData(db2);
        ToolRegistry reg2 = new ToolRegistry();
        for (Tool tool : new StudyTools(data2, workspace).tools()) {
            reg2.register(tool);
        }

        check("第一二节换算为 08:30-10:05", span("第一二节", "08:30", "10:05"), "");
        check("第 3 节换算为 10:25-11:10", span("第 3 节", "10:25", "11:10"), "");
        check("第 3-4 节换算为 10:25-12:00", span("第 3-4 节", "10:25", "12:00"), "");
        check("第 1、2 节换算为 08:30-10:05", span("第 1、2 节", "08:30", "10:05"), "");
        check("第 3 到 5 节跨午休取首尾", span("第 3 到 5 节", "10:25", "14:35"), "");
        check("第 11-12 节换算为 19:20-20:55", span("第 11-12 节", "19:20", "20:55"), "");
        check("第十二节换算为 20:10-20:55", span("第十二节", "20:10", "20:55"), "");
        check("第 13 节越界不换算", ClassSchedule.parse("第 13 节") == null
                && !ClassSchedule.mentions("第 13 节"), "");
        check("时间表覆盖 12 节", ClassSchedule.table().contains("第12节 20:10-20:55")
                && ClassSchedule.table().contains("第1节 08:30-09:15"), "");

        LlmResponse periodAdd = llm.chat(
                Arrays.asList(ChatMessage.user("周三第一二节有数据结构")), noTools);
        String periodArgs = periodAdd.hasToolCalls()
                ? periodAdd.toolCalls().get(0).arguments() : "";
        check("对话里节次命中加课工具", "add_course".equals(
                periodAdd.hasToolCalls() ? periodAdd.toolCalls().get(0).name() : ""), "");
        check("对话里节次换算起止时间", periodArgs.contains("08:30")
                && periodArgs.contains("10:05"), periodArgs);
        LlmResponse explicit = llm.chat(
                Arrays.asList(ChatMessage.user("周三 8:00-9:40 第一二节有数据结构")), noTools);
        String explicitArgs = explicit.hasToolCalls()
                ? explicit.toolCalls().get(0).arguments() : "";
        check("明确时间段优先于节次表", explicitArgs.contains("08:00")
                && explicitArgs.contains("09:40") && !explicitArgs.contains("08:30"), explicitArgs);
        LlmResponse vague = llm.chat(
                Arrays.asList(ChatMessage.user("上午第一二节有数据结构")), noTools);
        String vagueArgs = vague.hasToolCalls()
                ? vague.toolCalls().get(0).arguments() : "";
        check("上午不算特别说明", vagueArgs.contains("08:30")
                && vagueArgs.contains("10:05"), vagueArgs);
        LlmResponse periodUpdate = llm.chat(
                Arrays.asList(ChatMessage.user("把数据结构改到第一二节")), noTools);
        String updateArgs = periodUpdate.hasToolCalls()
                ? periodUpdate.toolCalls().get(0).arguments() : "";
        check("改课也按节次表换算", updateArgs.contains("08:30")
                && updateArgs.contains("10:05") && updateArgs.contains("数据结构"), updateArgs);

        Map<String, Object> rawCourse = Json.obj();
        rawCourse.put("name", "离散数学");
        rawCourse.put("dayOfWeek", "3");
        rawCourse.put("startTime", "第一二节");
        rawCourse.put("endTime", "");
        reg2.execute("add_course", Json.write(rawCourse));
        check("工具层兜底换算原样节次入参", !data2.courses().isEmpty()
                && "08:30".equals(data2.courses().get(0).startTime())
                && "10:05".equals(data2.courses().get(0).endTime()),
                data2.courses().isEmpty() ? "" : data2.courses().get(0).toString());

        System.out.println("------------------------------------------------------------");
        System.out.println("  合计 " + index + " 项，通过 " + passed + " 项，失败 " + failed + " 项");
        System.out.println("  结果：" + (failed == 0 ? "全部通过" : "存在失败用例"));
        System.out.println("============================================================");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static boolean span(String text, String start, String end) {
        ClassSchedule.Span value = ClassSchedule.parse(text);
        return value != null && start.equals(value.start()) && end.equals(value.end());
    }

    private static void check(String name, boolean condition, String detail) {
        index++;
        if (condition) {
            passed++;
        } else {
            failed++;
        }
        String mark = condition ? "PASS" : "FAIL";
        String suffix = detail == null || detail.isEmpty() ? "" : "  →  " + detail;
        if (suffix.length() > 90) {
            suffix = suffix.substring(0, 90) + "…";
        }
        System.out.printf("  [%s] %02d %s%s%n", mark, index, name, suffix);
    }
}
