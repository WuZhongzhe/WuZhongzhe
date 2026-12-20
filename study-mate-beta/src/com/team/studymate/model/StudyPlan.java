package com.team.studymate.model;

import com.team.studymate.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 学习计划，由自然语言目标自动拆解生成。
 * 一个计划包含若干天的学习项（PlanItem）。
 */
public class StudyPlan {

    private String id;
    private String goal;
    private String course;
    private String startDate;
    private String endDate;
    private int dailyMinutes;
    private String createdAt;
    private List<PlanItem> items = new ArrayList<>();

    public StudyPlan() {
    }

    public StudyPlan(String id, String goal, String course, String startDate, String endDate, int dailyMinutes) {
        this.id = id;
        this.goal = goal;
        this.course = course == null ? "" : course;
        this.startDate = startDate;
        this.endDate = endDate;
        this.dailyMinutes = dailyMinutes;
        this.createdAt = java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    public String id() {
        return id;
    }

    public String goal() {
        return goal;
    }

    public String course() {
        return course;
    }

    public String startDate() {
        return startDate;
    }

    public String endDate() {
        return endDate;
    }

    public int dailyMinutes() {
        return dailyMinutes;
    }

    public String createdAt() {
        return createdAt;
    }

    public List<PlanItem> items() {
        return items;
    }

    /** 已完成的学习项数量。 */
    public long finishedCount() {
        return items.stream().filter(PlanItem::done).count();
    }

    /** 计划进度百分比，无条目时返回 0。 */
    public int progress() {
        if (items.isEmpty()) {
            return 0;
        }
        return (int) Math.round(finishedCount() * 100.0 / items.size());
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = Json.obj();
        map.put("id", id);
        map.put("goal", goal);
        map.put("course", course);
        map.put("startDate", startDate);
        map.put("endDate", endDate);
        map.put("dailyMinutes", dailyMinutes);
        map.put("createdAt", createdAt);
        List<Object> list = new ArrayList<>();
        for (PlanItem item : items) {
            list.add(item.toMap());
        }
        map.put("items", list);
        return map;
    }

    public static StudyPlan fromMap(Map<String, Object> map) {
        StudyPlan plan = new StudyPlan(
                Json.text(map, "id"),
                Json.text(map, "goal"),
                Json.text(map, "course", ""),
                Json.text(map, "startDate"),
                Json.text(map, "endDate"),
                map.get("dailyMinutes") == null ? 60 : ((Number) map.get("dailyMinutes")).intValue());
        plan.createdAt = Json.text(map, "createdAt", "");
        Object raw = map.get("items");
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                plan.items.add(PlanItem.fromMap(Json.asObject(item)));
            }
        }
        return plan;
    }

    /** 计划中的单日学习项。 */
    public static class PlanItem {

        private String date;
        private String content;
        private int minutes;
        private boolean done;

        public PlanItem() {
        }

        public PlanItem(String date, String content, int minutes) {
            this.date = date;
            this.content = content;
            this.minutes = minutes;
            this.done = false;
        }

        public String date() {
            return date;
        }

        public String content() {
            return content;
        }

        public int minutes() {
            return minutes;
        }

        public boolean done() {
            return done;
        }

        public void setDone(boolean done) {
            this.done = done;
        }

        public void setDate(String date) {
            this.date = date;
        }

        public void setContent(String content) {
            this.content = content;
        }

        public void setMinutes(int minutes) {
            this.minutes = minutes;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = Json.obj();
            map.put("date", date);
            map.put("content", content);
            map.put("minutes", minutes);
            map.put("done", done);
            return map;
        }

        public static PlanItem fromMap(Map<String, Object> map) {
            PlanItem item = new PlanItem(Json.text(map, "date"), Json.text(map, "content"),
                    map.get("minutes") == null ? 0 : ((Number) map.get("minutes")).intValue());
            item.done = Boolean.TRUE.equals(map.get("done"));
            return item;
        }

        @Override
        public String toString() {
            return (done ? "[x] " : "[ ] ") + date + "（" + minutes + " 分钟）" + content;
        }
    }
}
