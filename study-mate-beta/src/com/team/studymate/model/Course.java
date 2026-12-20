package com.team.studymate.model;

import com.team.studymate.util.Json;

import java.util.Map;

/**
 * 课程与课表项。
 * dayOfWeek 采用 1~7 表示周一到周日，与 java.time.DayOfWeek 一致。
 */
public class Course {

    private String id;
    private String name;
    private String teacher;
    private int dayOfWeek;
    private String startTime;
    private String endTime;
    private String location;

    public Course() {
    }

    public Course(String id, String name, String teacher, int dayOfWeek,
                  String startTime, String endTime, String location) {
        this.id = id;
        this.name = name;
        this.teacher = teacher;
        this.dayOfWeek = dayOfWeek;
        this.startTime = startTime;
        this.endTime = endTime;
        this.location = location;
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String teacher() {
        return teacher;
    }

    public int dayOfWeek() {
        return dayOfWeek;
    }

    public String startTime() {
        return startTime;
    }

    public String endTime() {
        return endTime;
    }

    public String location() {
        return location;
    }

    public void setName(String name) {
        this.name = name;
    }

    public void setTeacher(String teacher) {
        this.teacher = teacher;
    }

    public void setDayOfWeek(int dayOfWeek) {
        this.dayOfWeek = dayOfWeek;
    }

    public void setStartTime(String startTime) {
        this.startTime = startTime;
    }

    public void setEndTime(String endTime) {
        this.endTime = endTime;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public static final String[] WEEKDAY_NAMES = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    public String weekdayName() {
        int index = dayOfWeek - 1;
        return index >= 0 && index < WEEKDAY_NAMES.length ? WEEKDAY_NAMES[index] : "未知";
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = Json.obj();
        map.put("id", id);
        map.put("name", name);
        map.put("teacher", teacher == null ? "" : teacher);
        map.put("dayOfWeek", dayOfWeek);
        map.put("startTime", startTime);
        map.put("endTime", endTime);
        map.put("location", location == null ? "" : location);
        return map;
    }

    public static Course fromMap(Map<String, Object> map) {
        return new Course(
                Json.text(map, "id"),
                Json.text(map, "name"),
                Json.text(map, "teacher", ""),
                ((Number) map.get("dayOfWeek")).intValue(),
                Json.text(map, "startTime"),
                Json.text(map, "endTime"),
                Json.text(map, "location", ""));
    }

    @Override
    public String toString() {
        return weekdayName() + " " + startTime + "-" + endTime + " " + name
                + (location == null || location.isEmpty() ? "" : " @" + location);
    }
}
