package com.team.studymate.model;

import com.team.studymate.util.Json;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;

/**
 * 学习任务与截止事项（DDL）。
 * deadline 以 yyyy-MM-dd 字符串保存，便于 JSON 存储与展示。
 */
public class Task {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private String id;
    private String title;
    private String course;
    private String deadline;
    private int priority;
    private boolean done;
    private String createdAt;

    public Task() {
    }

    public Task(String id, String title, String course, String deadline, int priority) {
        this.id = id;
        this.title = title;
        this.course = course == null ? "" : course;
        this.deadline = deadline;
        this.priority = priority;
        this.done = false;
        this.createdAt = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    public String id() {
        return id;
    }

    public String title() {
        return title;
    }

    public String course() {
        return course;
    }

    public String deadline() {
        return deadline;
    }

    public int priority() {
        return priority;
    }

    public boolean done() {
        return done;
    }

    public void setDone(boolean done) {
        this.done = done;
    }

    public String createdAt() {
        return createdAt;
    }

    /** 距截止日还剩几天，负数表示已过期，无法解析时返回 null。 */
    public Long daysLeft() {
        try {
            LocalDate target = LocalDate.parse(deadline, FORMATTER);
            return java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), target);
        } catch (DateTimeParseException | NullPointerException e) {
            return null;
        }
    }

    /** 优先级文案，供模型与前端直接展示。 */
    public String priorityName() {
        switch (priority) {
            case 3:
                return "高";
            case 2:
                return "中";
            default:
                return "低";
        }
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = Json.obj();
        map.put("id", id);
        map.put("title", title);
        map.put("course", course);
        map.put("deadline", deadline);
        map.put("priority", priority);
        map.put("done", done);
        map.put("createdAt", createdAt);
        return map;
    }

    public static Task fromMap(Map<String, Object> map) {
        Task task = new Task(
                Json.text(map, "id"),
                Json.text(map, "title"),
                Json.text(map, "course", ""),
                Json.text(map, "deadline"),
                map.get("priority") == null ? 1 : ((Number) map.get("priority")).intValue());
        task.done = Boolean.TRUE.equals(map.get("done"));
        task.createdAt = Json.text(map, "createdAt", "");
        return task;
    }

    @Override
    public String toString() {
        Long left = daysLeft();
        String tail = left == null ? "" : (left < 0 ? "（已逾期 " + (-left) + " 天）" : "（还剩 " + left + " 天）");
        return (done ? "[x] " : "[ ] ") + title
                + (course == null || course.isEmpty() ? "" : " · " + course)
                + " 截止 " + deadline + tail
                + " 优先级" + priorityName();
    }
}
