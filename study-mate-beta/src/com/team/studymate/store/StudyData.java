package com.team.studymate.store;

import com.team.studymate.model.Course;
import com.team.studymate.model.StudyPlan;
import com.team.studymate.model.Task;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 学习助手的全部数据访问入口。对外接口与 alpha 阶段保持一致，
 * 底层由 JSON 文件换成 SQLite 关系表，并按当前账户隔离数据。
 *
 * <p>读取时缓存本次请求拿到的对象列表，saveXxx 把列表全量写回，
 * 因此工具层「改字段后保存」的写法不需要改动。
 */
public final class StudyData {

    private final Database database;
    private final ThreadLocal<List<Course>> courseCache = new ThreadLocal<>();
    private final ThreadLocal<List<Task>> taskCache = new ThreadLocal<>();
    private final ThreadLocal<List<StudyPlan>> planCache = new ThreadLocal<>();

    public StudyData(Database database) {
        this.database = database;
    }

    public Database database() {
        return database;
    }

    public List<Course> courses() {
        List<Course> list = new ArrayList<>();
        for (Map<String, Object> row : database.courses()) {
            list.add(Course.fromMap(row));
        }
        courseCache.set(list);
        return list;
    }

    public void addCourse(Course course) {
        database.insertCourse(course.toMap());
    }

    public void removeCourse(Course course) {
        database.deleteCourse(course.id());
    }

    public void saveCourses() {
        List<Course> list = courseCache.get();
        if (list == null) {
            return;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Course course : list) {
            rows.add(course.toMap());
        }
        database.replaceCourses(rows);
    }

    public void clearCourses() {
        database.clearCourses();
    }

    public List<Task> tasks() {
        List<Task> list = new ArrayList<>();
        for (Map<String, Object> row : database.tasks()) {
            list.add(Task.fromMap(row));
        }
        taskCache.set(list);
        return list;
    }

    public void addTask(Task task) {
        database.insertTask(task.toMap());
    }

    public void removeTask(Task task) {
        database.deleteTask(task.id());
    }

    public void saveTasks() {
        List<Task> list = taskCache.get();
        if (list == null) {
            return;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Task task : list) {
            rows.add(task.toMap());
        }
        database.replaceTasks(rows);
    }

    public List<StudyPlan> plans() {
        List<StudyPlan> list = new ArrayList<>();
        for (Map<String, Object> row : database.plans()) {
            list.add(StudyPlan.fromMap(row));
        }
        planCache.set(list);
        return list;
    }

    public void addPlan(StudyPlan plan) {
        database.insertPlan(plan.toMap());
    }

    public void removePlan(StudyPlan plan) {
        database.deletePlan(plan.id());
    }

    public void clearPlans() {
        database.clearPlans();
    }

    public void savePlans() {
        List<StudyPlan> list = planCache.get();
        if (list == null) {
            return;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (StudyPlan plan : list) {
            rows.add(plan.toMap());
        }
        database.replacePlans(rows);
    }

    /** 生成短 ID，保证同一份数据中不重复即可。 */
    public static String newId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
