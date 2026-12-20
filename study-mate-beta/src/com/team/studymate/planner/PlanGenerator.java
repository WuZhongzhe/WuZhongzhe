package com.team.studymate.planner;

import com.team.studymate.model.StudyPlan;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 学习计划生成器：把一句自然语言目标拆解成逐日可执行的学习安排。
 *
 * <p>拆解策略参考了三条常见的备考经验：
 * <ol>
 *   <li>先把知识点按天均分，避免前松后紧；</li>
 *   <li>每隔几天插入一次回顾，对应间隔复习的做法；</li>
 *   <li>最后一天固定留作总复习与自测，不当作新知识推进。</li>
 * </ol>
 */
public final class PlanGenerator {

    /** 单次拆解最多安排的天数，避免目标过于遥远导致计划失真。 */
    private static final int MAX_DAYS = 60;
    /** 默认每日学习时长（分钟）。 */
    private static final int DEFAULT_MINUTES = 90;
    /** 每隔几天插入一次回顾。 */
    private static final int REVIEW_INTERVAL = 3;

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private PlanGenerator() {
    }

    /**
     * 生成学习计划。
     *
     * @param goal         自然语言目标，例如“复习离散数学准备期末考”
     * @param course       关联课程，可为空
     * @param deadlineText 截止日期，支持 2026-11-20、10天后、两周后、明天 等写法
     * @param topicsText   知识点，逗号分隔，可为空
     * @param dailyMinutes 每日学习时长，小于等于 0 时用默认值
     * @return 生成的计划
     */
    public static StudyPlan generate(String goal, String course, String deadlineText,
                                     String topicsText, int dailyMinutes) {
        LocalDate today = LocalDate.now();
        LocalDate deadline = parseDeadline(deadlineText);
        if (deadline == null) {
            throw new IllegalArgumentException("无法识别截止日期：" + deadlineText
                    + "，请写成 2026-11-20、10天后 或 明天");
        }
        long days = ChronoUnit.DAYS.between(today, deadline) + 1;
        if (days <= 0) {
            throw new IllegalArgumentException("截止日期已过去，无法生成计划");
        }
        if (days > MAX_DAYS) {
            throw new IllegalArgumentException("距离截止还有 " + days + " 天，超出单次计划上限 "
                    + MAX_DAYS + " 天，建议先制定阶段性目标");
        }
        int minutes = dailyMinutes > 0 ? dailyMinutes : DEFAULT_MINUTES;

        List<String> topics = splitTopics(topicsText);
        StudyPlan plan = new StudyPlan(com.team.studymate.store.StudyData.newId(),
                goal, course, today.format(FORMATTER), deadline.format(FORMATTER), minutes);
        plan.items().addAll(topics.isEmpty()
                ? buildGenericItems(today, (int) days, goal, minutes)
                : buildTopicItems(today, (int) days, topics, minutes));
        return plan;
    }

    /** 解析截止日期，支持绝对日期、相对天数以及“周几/下周几”等写法。 */
    public static LocalDate parseDeadline(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String raw = text.trim();
        try {
            return LocalDate.parse(raw, FORMATTER);
        } catch (DateTimeParseException ignored) {
            // 不是绝对日期时继续按相对写法解析
        }
        LocalDate now = LocalDate.now();
        if (raw.equals("今天")) {
            return now;
        }
        if (raw.equals("明天")) {
            return now.plusDays(1);
        }
        if (raw.equals("后天")) {
            return now.plusDays(2);
        }
        // 周几 / 本周几 / 下周几，例如“下周三前要交实验报告”
        java.util.regex.Matcher weekday = java.util.regex.Pattern
                .compile("(下下|下|本|这)?\\s*(?:周|星期|礼拜)\\s*([一二三四五六日天1-7])").matcher(raw);
        if (weekday.find()) {
            int target = weekdayValue(weekday.group(2));
            LocalDate base = now;
            String prefix = weekday.group(1);
            int offset = 0;
            if ("下".equals(prefix)) {
                offset = 7;
            } else if ("下下".equals(prefix)) {
                offset = 14;
            }
            int delta = (target - now.getDayOfWeek().getValue() + 7) % 7;
            return base.plusDays(offset + delta);
        }
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("(\\d+)\\s*(天|周|个?月)后?").matcher(raw);
        if (matcher.find()) {
            int amount = Integer.parseInt(matcher.group(1));
            switch (matcher.group(2)) {
                case "天":
                    return now.plusDays(amount);
                case "周":
                case "个周":
                    return now.plusWeeks(amount);
                default:
                    return now.plusMonths(amount);
            }
        }
        return null;
    }

    /** 把中文或数字写法统一成 1~7（周一到周日）。 */
    private static int weekdayValue(String token) {
        switch (token) {
            case "一":
            case "1":
                return 1;
            case "二":
            case "2":
                return 2;
            case "三":
            case "3":
                return 3;
            case "四":
            case "4":
                return 4;
            case "五":
            case "5":
                return 5;
            case "六":
            case "6":
                return 6;
            default:
                return 7;
        }
    }

    private static List<String> splitTopics(String topicsText) {
        List<String> topics = new ArrayList<>();
        if (topicsText == null || topicsText.trim().isEmpty()) {
            return topics;
        }
        for (String part : topicsText.split("[,，、;；]")) {
            String topic = part.trim();
            if (!topic.isEmpty()) {
                topics.add(topic);
            }
        }
        return topics;
    }

    /** 指定了知识点：先按天均分学习，知识点学完后转为练习与复盘，末日留作总复习。 */
    private static List<StudyPlan.PlanItem> buildTopicItems(LocalDate start, int days,
                                                            List<String> topics, int minutes) {
        List<StudyPlan.PlanItem> items = new ArrayList<>();
        int studyDays = Math.max(days - 1, 1);
        // 知识点多于天数时一天学多个；知识点少于天数时剩下的天数转为练习
        int perDay = (int) Math.max(1, Math.ceil(topics.size() * 1.0 / studyDays));
        int topicIndex = 0;
        int practiceRound = 0;

        for (int day = 0; day < days; day++) {
            LocalDate date = start.plusDays(day);
            if (day == days - 1 && days > 1) {
                items.add(new StudyPlan.PlanItem(date.format(FORMATTER),
                        "总复习：通读笔记与错题，做一次完整自测", minutes + 30));
                continue;
            }
            String content;
            if (topicIndex < topics.size()) {
                StringBuilder names = new StringBuilder();
                int count = 0;
                while (count < perDay && topicIndex < topics.size()) {
                    if (names.length() > 0) {
                        names.append("、");
                    }
                    names.append(topics.get(topicIndex++));
                    count++;
                }
                content = "学习 " + names;
            } else {
                // 知识点已过完，转入练习阶段，每次轮换重点，保证每天内容不重复
                String focus = topics.get(practiceRound % topics.size());
                String second = topics.size() > 1
                        ? "、" + topics.get((practiceRound + 1) % topics.size()) : "";
                content = (practiceRound % 2 == 0
                        ? "强化练习：针对 " + focus + second + " 做题并记录错题"
                        : "错题复盘：重做 " + focus + second + " 的错题并整理笔记");
                practiceRound++;
            }
            // 每隔几天追加一次回顾，强化记忆
            if (day > 0 && day % REVIEW_INTERVAL == 0) {
                content += "；并快速回顾前两天的内容";
            }
            items.add(new StudyPlan.PlanItem(date.format(FORMATTER), content, minutes));
        }
        return items;
    }

    /** 未指定知识点：按“梳理—推进—做题—总复习”四个阶段安排。 */
    private static List<StudyPlan.PlanItem> buildGenericItems(LocalDate start, int days,
                                                              String goal, int minutes) {
        List<StudyPlan.PlanItem> items = new ArrayList<>();
        List<String> phases = Arrays.asList(
                "明确范围：梳理大纲、考点与资料清单",
                "系统推进：按章节逐个攻克并记录疑点",
                "强化练习：做习题与往年题，整理错题",
                "总复习：通读笔记与错题，做一次完整自测");
        for (int day = 0; day < days; day++) {
            LocalDate date = start.plusDays(day);
            String content;
            if (days == 1) {
                content = "集中冲刺：" + goal + "——先快速梳理重点，再做题查漏";
            } else if (day == 0) {
                content = phases.get(0) + "（目标：" + goal + "）";
            } else if (day == days - 1) {
                content = phases.get(3);
            } else if (day == days - 2) {
                content = phases.get(2);
            } else if (day % REVIEW_INTERVAL == 0) {
                content = "回顾已学内容并重做错题，然后继续" + phases.get(1);
            } else {
                content = phases.get(1) + "（第 " + (day + 1) + " 天）";
            }
            items.add(new StudyPlan.PlanItem(date.format(FORMATTER), content, day == days - 1 ? minutes + 30 : minutes));
        }
        return items;
    }
}
