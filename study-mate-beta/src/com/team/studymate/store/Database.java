package com.team.studymate.store;

import com.team.studymate.util.Json;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * SQLite 持久层：按作业二的关系模式建表，课程、任务、计划、会话、消息与
 * 工具轨迹全部入库，并以 user_id 做账户级隔离。
 *
 * <p>只依赖标准 JDBC 接口，驱动由 lib 目录下的 sqlite-jdbc 提供。
 * 若目标文件系统不允许 SQLite 创建文件，会自动改用临时目录并打印提示。
 */
public final class Database {

    public static final String GUEST = "guest";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Connection connection;
    private final Path dbPath;
    private final ThreadLocal<String> currentUser = new ThreadLocal<>();

    public Database(Path workspace, Path configured) {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("缺少 SQLite 驱动，请确认 lib 目录下的 jar 已加入 classpath", e);
        }
        Path target = configured == null ? workspace.resolve("studymate.db") : configured.toAbsolutePath().normalize();
        Connection opened = null;
        try {
            Files.createDirectories(target.getParent());
            opened = DriverManager.getConnection("jdbc:sqlite:" + target);
        } catch (Exception e) {
            Path fallback = Paths.get(System.getProperty("java.io.tmpdir"), "studymate.db");
            System.out.println("提示：工作区目录无法创建 SQLite 文件，已改用 " + fallback);
            try {
                opened = DriverManager.getConnection("jdbc:sqlite:" + fallback);
                target = fallback;
            } catch (Exception inner) {
                throw new IllegalStateException("无法创建数据库", inner);
            }
        }
        this.connection = opened;
        this.dbPath = target;
        ensureSchema();
        ensureGuest();
        migrateLegacyJson(workspace);
        System.out.println("数据库文件：" + dbPath);
    }

    public Path dbPath() {
        return dbPath;
    }

    /** 当前请求所属账户；未登录时统一落到 guest，保证原有演示入口不变。 */
    public String currentUser() {
        String user = currentUser.get();
        return user == null || user.trim().isEmpty() ? GUEST : user.trim();
    }

    public void setUser(String username) {
        currentUser.set(username == null || username.trim().isEmpty() ? GUEST : username.trim());
    }

    public void clearUser() {
        currentUser.remove();
    }

    private void ensureSchema() {
        String[] ddl = {
                "create table if not exists users ("
                        + "id integer primary key autoincrement, username text unique not null, "
                        + "salt text not null, password_hash text not null, created_at text not null)",
                "create table if not exists sessions ("
                        + "token text primary key, user_id integer not null, created_at text not null)",
                "create table if not exists courses ("
                        + "id text primary key, user_id integer not null, name text not null, teacher text, "
                        + "day_of_week integer not null, start_time text, end_time text, location text)",
                "create table if not exists tasks ("
                        + "id text primary key, user_id integer not null, title text not null, course text, "
                        + "deadline text, priority integer, done integer default 0, created_at text)",
                "create table if not exists plans ("
                        + "id text primary key, user_id integer not null, goal text, course text, "
                        + "start_date text, end_date text, daily_minutes integer, created_at text)",
                "create table if not exists plan_items ("
                        + "plan_id text not null, seq integer not null, user_id integer not null, "
                        + "item_date text, content text, minutes integer, done integer default 0, "
                        + "primary key(plan_id, seq))",
                "create table if not exists conversations ("
                        + "id text primary key, user_id integer not null, title text not null, updated_at text not null)",
                "create table if not exists messages ("
                        + "id integer primary key autoincrement, user_id integer not null, conversation_id text not null, "
                        + "role text not null, content text, created_at text not null)",
                "create table if not exists tool_traces ("
                        + "id integer primary key autoincrement, user_id integer not null, conversation_id text not null, "
                        + "tool_name text, arguments text, result_preview text, line_text text, created_at text not null)",
                "create index if not exists idx_courses_user on courses(user_id)",
                "create index if not exists idx_tasks_user on tasks(user_id)",
                "create index if not exists idx_plans_user on plans(user_id)",
                "create index if not exists idx_messages_conv on messages(conversation_id, id)",
                "create index if not exists idx_traces_conv on tool_traces(conversation_id, id)"
        };
        try (Statement statement = connection.createStatement()) {
            for (String sql : ddl) {
                statement.executeUpdate(sql);
            }
        } catch (Exception e) {
            throw new IllegalStateException("建表失败", e);
        }
    }

    private void ensureGuest() {
        try {
            update("insert or ignore into users(username,salt,password_hash,created_at) values(?,?,?,?)",
                    GUEST, "", "", now());
        } catch (Exception e) {
            throw new IllegalStateException("初始化默认账户失败", e);
        }
    }

    public synchronized long userId() {
        return userId(currentUser());
    }

    private long userId(String username) {
        try {
            List<Map<String, Object>> rows = query("select id from users where username=?", username);
            if (rows.isEmpty()) {
                update("insert into users(username,salt,password_hash,created_at) values(?,?,?,?)",
                        username, "", "", now());
                rows = query("select id from users where username=?", username);
            }
            return ((Number) rows.get(0).get("id")).longValue();
        } catch (Exception e) {
            throw new IllegalStateException("读取账户失败", e);
        }
    }

    /** 注册账户，用户名已存在时返回 false。 */
    public synchronized boolean register(String username, String password) {
        if (username == null || username.trim().isEmpty() || password == null || password.length() < 4) {
            return false;
        }
        String name = username.trim();
        if (GUEST.equalsIgnoreCase(name) || name.length() > 24) {
            return false;
        }
        try {
            if (!query("select id from users where username=?", name).isEmpty()) {
                return false;
            }
            String salt = randomHex(16);
            update("insert into users(username,salt,password_hash,created_at) values(?,?,?,?)",
                    name, salt, hash(password, salt), now());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 校验密码，成功返回用户名。 */
    public synchronized String authenticate(String username, String password) {
        if (username == null || password == null) {
            return null;
        }
        try {
            List<Map<String, Object>> rows = query(
                    "select username,salt,password_hash from users where username=?", username.trim());
            if (rows.isEmpty()) {
                return null;
            }
            Map<String, Object> row = rows.get(0);
            String salt = String.valueOf(row.get("salt"));
            String stored = String.valueOf(row.get("password_hash"));
            return constantEquals(hash(password, salt), stored) ? String.valueOf(row.get("username")) : null;
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized String issueToken(String username) {
        String token = randomHex(24);
        try {
            update("insert into sessions(token,user_id,created_at) values(?,?,?)",
                    token, userId(username), now());
        } catch (Exception e) {
            throw new IllegalStateException("创建登录凭证失败", e);
        }
        return token;
    }

    public synchronized String userForToken(String token) {
        if (token == null || token.trim().isEmpty()) {
            return null;
        }
        try {
            List<Map<String, Object>> rows = query(
                    "select u.username from sessions s join users u on u.id=s.user_id where s.token=?", token.trim());
            return rows.isEmpty() ? null : String.valueOf(rows.get(0).get("username"));
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized void revokeToken(String token) {
        if (token == null || token.trim().isEmpty()) {
            return;
        }
        try {
            update("delete from sessions where token=?", token.trim());
        } catch (Exception ignored) {
            // 退出登录失败不影响使用
        }
    }

    // ---------- 课程 ----------

    public synchronized List<Map<String, Object>> courses() {
        List<Map<String, Object>> result = new ArrayList<>();
        try {
            List<Map<String, Object>> rows = query(
                    "select id,name,teacher,day_of_week,start_time,end_time,location from courses "
                            + "where user_id=? order by day_of_week,start_time", userId());
            for (Map<String, Object> row : rows) {
                Map<String, Object> map = Json.obj();
                map.put("id", text(row.get("id")));
                map.put("name", text(row.get("name")));
                map.put("teacher", text(row.get("teacher")));
                map.put("dayOfWeek", number(row.get("day_of_week")));
                map.put("startTime", text(row.get("start_time")));
                map.put("endTime", text(row.get("end_time")));
                map.put("location", text(row.get("location")));
                result.add(map);
            }
        } catch (Exception e) {
            throw new IllegalStateException("读取课程失败", e);
        }
        return result;
    }

    public synchronized void replaceCourses(List<Map<String, Object>> rows) {
        try {
            long uid = userId();
            update("delete from courses where user_id=?", uid);
            for (Map<String, Object> row : rows) {
                insertCourse(uid, row);
            }
        } catch (Exception e) {
            throw new IllegalStateException("保存课程失败", e);
        }
    }

    public synchronized void insertCourse(Map<String, Object> row) {
        try {
            insertCourse(userId(), row);
        } catch (Exception e) {
            throw new IllegalStateException("添加课程失败", e);
        }
    }

    private void insertCourse(long uid, Map<String, Object> row) throws Exception {
        update("insert or replace into courses(id,user_id,name,teacher,day_of_week,start_time,end_time,location) "
                        + "values(?,?,?,?,?,?,?,?)",
                text(row.get("id")), uid, text(row.get("name")), text(row.get("teacher")),
                number(row.get("dayOfWeek")), text(row.get("startTime")), text(row.get("endTime")),
                text(row.get("location")));
    }

    public synchronized void deleteCourse(String id) {
        try {
            update("delete from courses where id=? and user_id=?", id, userId());
        } catch (Exception e) {
            throw new IllegalStateException("删除课程失败", e);
        }
    }

    public synchronized void clearCourses() {
        try {
            update("delete from courses where user_id=?", userId());
        } catch (Exception e) {
            throw new IllegalStateException("清空课表失败", e);
        }
    }

    // ---------- 任务 ----------

    public synchronized List<Map<String, Object>> tasks() {
        List<Map<String, Object>> result = new ArrayList<>();
        try {
            List<Map<String, Object>> rows = query(
                    "select id,title,course,deadline,priority,done,created_at from tasks "
                            + "where user_id=? order by deadline", userId());
            for (Map<String, Object> row : rows) {
                Map<String, Object> map = Json.obj();
                map.put("id", text(row.get("id")));
                map.put("title", text(row.get("title")));
                map.put("course", text(row.get("course")));
                map.put("deadline", text(row.get("deadline")));
                map.put("priority", number(row.get("priority")));
                map.put("done", number(row.get("done")) == 1);
                map.put("createdAt", text(row.get("created_at")));
                result.add(map);
            }
        } catch (Exception e) {
            throw new IllegalStateException("读取任务失败", e);
        }
        return result;
    }

    public synchronized void replaceTasks(List<Map<String, Object>> rows) {
        try {
            long uid = userId();
            update("delete from tasks where user_id=?", uid);
            for (Map<String, Object> row : rows) {
                insertTask(uid, row);
            }
        } catch (Exception e) {
            throw new IllegalStateException("保存任务失败", e);
        }
    }

    public synchronized void insertTask(Map<String, Object> row) {
        try {
            insertTask(userId(), row);
        } catch (Exception e) {
            throw new IllegalStateException("添加任务失败", e);
        }
    }

    private void insertTask(long uid, Map<String, Object> row) throws Exception {
        update("insert or replace into tasks(id,user_id,title,course,deadline,priority,done,created_at) "
                        + "values(?,?,?,?,?,?,?,?)",
                text(row.get("id")), uid, text(row.get("title")), text(row.get("course")),
                text(row.get("deadline")), number(row.get("priority")),
                Boolean.TRUE.equals(row.get("done")) ? 1 : 0, text(row.get("createdAt")));
    }

    public synchronized void deleteTask(String id) {
        try {
            update("delete from tasks where id=? and user_id=?", id, userId());
        } catch (Exception e) {
            throw new IllegalStateException("删除任务失败", e);
        }
    }

    // ---------- 计划与计划项 ----------

    public synchronized List<Map<String, Object>> plans() {
        List<Map<String, Object>> result = new ArrayList<>();
        try {
            long uid = userId();
            List<Map<String, Object>> rows = query(
                    "select id,goal,course,start_date,end_date,daily_minutes,created_at from plans "
                            + "where user_id=? order by rowid", uid);
            for (Map<String, Object> row : rows) {
                String id = text(row.get("id"));
                Map<String, Object> map = Json.obj();
                map.put("id", id);
                map.put("goal", text(row.get("goal")));
                map.put("course", text(row.get("course")));
                map.put("startDate", text(row.get("start_date")));
                map.put("endDate", text(row.get("end_date")));
                map.put("dailyMinutes", number(row.get("daily_minutes")));
                map.put("createdAt", text(row.get("created_at")));
                List<Object> items = new ArrayList<>();
                List<Map<String, Object>> itemRows = query(
                        "select item_date,content,minutes,done from plan_items "
                                + "where plan_id=? and user_id=? order by seq", id, uid);
                for (Map<String, Object> item : itemRows) {
                    Map<String, Object> itemMap = Json.obj();
                    itemMap.put("date", text(item.get("item_date")));
                    itemMap.put("content", text(item.get("content")));
                    itemMap.put("minutes", number(item.get("minutes")));
                    itemMap.put("done", number(item.get("done")) == 1);
                    items.add(itemMap);
                }
                map.put("items", items);
                result.add(map);
            }
        } catch (Exception e) {
            throw new IllegalStateException("读取计划失败", e);
        }
        return result;
    }

    public synchronized void replacePlans(List<Map<String, Object>> rows) {
        try {
            long uid = userId();
            update("delete from plan_items where user_id=?", uid);
            update("delete from plans where user_id=?", uid);
            for (Map<String, Object> row : rows) {
                insertPlan(uid, row);
            }
        } catch (Exception e) {
            throw new IllegalStateException("保存计划失败", e);
        }
    }

    public synchronized void insertPlan(Map<String, Object> row) {
        try {
            insertPlan(userId(), row);
        } catch (Exception e) {
            throw new IllegalStateException("添加计划失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    private void insertPlan(long uid, Map<String, Object> row) throws Exception {
        String id = text(row.get("id"));
        update("insert or replace into plans(id,user_id,goal,course,start_date,end_date,daily_minutes,created_at) "
                        + "values(?,?,?,?,?,?,?,?)",
                id, uid, text(row.get("goal")), text(row.get("course")), text(row.get("startDate")),
                text(row.get("endDate")), number(row.get("dailyMinutes")), text(row.get("createdAt")));
        Object raw = row.get("items");
        if (raw instanceof List) {
            int seq = 0;
            for (Object entry : (List<Object>) raw) {
                Map<String, Object> item = Json.asObject(entry);
                update("insert or replace into plan_items(plan_id,seq,user_id,item_date,content,minutes,done) "
                                + "values(?,?,?,?,?,?,?)",
                        id, seq++, uid, text(item.get("date")), text(item.get("content")),
                        number(item.get("minutes")), Boolean.TRUE.equals(item.get("done")) ? 1 : 0);
            }
        }
    }

    public synchronized void deletePlan(String id) {
        try {
            update("delete from plan_items where plan_id=? and user_id=?", id, userId());
            update("delete from plans where id=? and user_id=?", id, userId());
        } catch (Exception e) {
            throw new IllegalStateException("删除计划失败", e);
        }
    }

    public synchronized void clearPlans() {
        try {
            update("delete from plan_items where user_id=?", userId());
            update("delete from plans where user_id=?", userId());
        } catch (Exception e) {
            throw new IllegalStateException("清空计划失败", e);
        }
    }

    // ---------- 会话、消息与轨迹 ----------

    public synchronized void ensureConversation(String id) {
        try {
            update("insert or ignore into conversations(id,user_id,title,updated_at) values(?,?,?,?)",
                    id, userId(), "新会话", now());
        } catch (Exception e) {
            throw new IllegalStateException("创建会话失败", e);
        }
    }

    public synchronized String conversationTitle(String id) {
        try {
            List<Map<String, Object>> rows = query(
                    "select title from conversations where id=? and user_id=?", id, userId());
            return rows.isEmpty() ? "新会话" : text(rows.get(0).get("title"));
        } catch (Exception e) {
            return "新会话";
        }
    }

    public synchronized void renameConversation(String id, String title) {
        try {
            update("update conversations set title=?,updated_at=? where id=? and user_id=?",
                    title, now(), id, userId());
        } catch (Exception e) {
            throw new IllegalStateException("命名会话失败", e);
        }
    }

    public synchronized void touchConversation(String id) {
        try {
            update("update conversations set updated_at=? where id=? and user_id=?", now(), id, userId());
        } catch (Exception ignored) {
            // 时间戳更新失败不影响消息保存
        }
    }

    public synchronized List<Map<String, Object>> conversations() {
        try {
            List<Map<String, Object>> rows = query(
                    "select id,title,updated_at from conversations where user_id=? order by updated_at desc", userId());
            List<Map<String, Object>> result = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                Map<String, Object> item = Json.obj();
                item.put("id", text(row.get("id")));
                item.put("title", text(row.get("title")));
                item.put("updatedAt", text(row.get("updated_at")));
                result.add(item);
            }
            return result;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /** 会话搜索：同时匹配标题与消息正文，返回会话摘要列表。 */
    public synchronized List<Map<String, Object>> searchConversations(String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return conversations();
        }
        String like = "%" + keyword.trim() + "%";
        try {
            List<Map<String, Object>> rows = query(
                    "select distinct c.id,c.title,c.updated_at from conversations c "
                            + "left join messages m on m.conversation_id=c.id and m.user_id=c.user_id "
                            + "where c.user_id=? and (c.title like ? or m.content like ?) "
                            + "order by c.updated_at desc", userId(), like, like);
            List<Map<String, Object>> result = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                Map<String, Object> item = Json.obj();
                item.put("id", text(row.get("id")));
                item.put("title", text(row.get("title")));
                item.put("updatedAt", text(row.get("updated_at")));
                result.add(item);
            }
            return result;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public synchronized void appendMessage(String id, String role, String content) {
        try {
            update("insert into messages(user_id,conversation_id,role,content,created_at) "
                    + "values(?,?,?,?,?)", userId(), id, role, content == null ? "" : content, now());
            touchConversation(id);
        } catch (Exception e) {
            throw new IllegalStateException("保存消息失败", e);
        }
    }

    public synchronized List<Map<String, Object>> messages(String id) {
        try {
            List<Map<String, Object>> rows = query(
                    "select role,content,created_at from messages "
                            + "where conversation_id=? and user_id=? order by id", id, userId());
            List<Map<String, Object>> result = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                Map<String, Object> item = Json.obj();
                item.put("role", text(row.get("role")));
                item.put("content", text(row.get("content")));
                item.put("createdAt", text(row.get("created_at")));
                result.add(item);
            }
            return result;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public synchronized int messageCount(String id) {
        try {
            List<Map<String, Object>> rows = query(
                    "select count(*) as n from messages where conversation_id=? and user_id=?", id, userId());
            return rows.isEmpty() ? 0 : number(rows.get(0).get("n"));
        } catch (Exception e) {
            return 0;
        }
    }

    /** 把一轮对话里的工具调用逐行落盘，切换会话后仍可回看。 */
    public synchronized void appendTrace(String id, String line) {
        if (line == null || line.trim().isEmpty()) {
            return;
        }
        String tool = "";
        String arguments = "";
        String preview = "";
        int call = line.indexOf("调用 ");
        int param = line.indexOf(" 参数 ");
        int arrow = line.indexOf(" → ");
        if (call >= 0) {
            tool = line.substring(call + 3, param > call ? param : line.length()).trim();
        }
        if (param >= 0) {
            arguments = line.substring(param + 4, arrow > param ? arrow : line.length()).trim();
        }
        if (arrow >= 0) {
            preview = line.substring(arrow + 3).trim();
        }
        try {
            update("insert into tool_traces(user_id,conversation_id,tool_name,arguments,result_preview,line_text,created_at) "
                    + "values(?,?,?,?,?,?,?)", userId(), id, tool, arguments, preview, line, now());
        } catch (Exception e) {
            throw new IllegalStateException("保存工具轨迹失败", e);
        }
    }

    public synchronized List<Map<String, Object>> traces(String id) {
        try {
            List<Map<String, Object>> rows = query(
                    "select tool_name,arguments,result_preview,line_text,created_at from tool_traces "
                            + "where conversation_id=? and user_id=? order by id", id, userId());
            List<Map<String, Object>> result = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                Map<String, Object> item = Json.obj();
                item.put("tool", text(row.get("tool_name")));
                item.put("arguments", text(row.get("arguments")));
                item.put("result", text(row.get("result_preview")));
                item.put("line", text(row.get("line_text")));
                item.put("createdAt", text(row.get("created_at")));
                result.add(item);
            }
            return result;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public synchronized void clearConversation(String id) {
        try {
            long uid = userId();
            update("delete from messages where conversation_id=? and user_id=?", id, uid);
            update("delete from tool_traces where conversation_id=? and user_id=?", id, uid);
            update("delete from conversations where id=? and user_id=?", id, uid);
        } catch (Exception e) {
            throw new IllegalStateException("清空会话失败", e);
        }
    }

    // ---------- 旧 JSON 迁移 ----------

    /** 首次启动时把 alpha 阶段的三份 JSON 导入 guest 账户，原文件保留作备份。 */
    private void migrateLegacyJson(Path workspace) {
        setUser(GUEST);
        try {
            long uid = userId();
            List<Map<String, Object>> existing = query(
                    "select (select count(*) from courses where user_id=?) + "
                            + "(select count(*) from tasks where user_id=?) + "
                            + "(select count(*) from plans where user_id=?) as n", uid, uid, uid);
            if (!existing.isEmpty() && number(existing.get(0).get("n")) > 0) {
                return;
            }
            importJson(workspace.resolve("courses.json"), uid, "course");
            importJson(workspace.resolve("tasks.json"), uid, "task");
            importJson(workspace.resolve("plans.json"), uid, "plan");
        } catch (Exception e) {
            System.out.println("提示：旧数据迁移未完成，可继续使用：" + e.getMessage());
        } finally {
            clearUser();
        }
    }

    private void importJson(Path file, long uid, String kind) throws Exception {
        if (!Files.isRegularFile(file)) {
            return;
        }
        Object parsed = Json.parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
        List<Object> raw;
        if (parsed instanceof List) {
            raw = Json.asArray(parsed);
        } else {
            Map<String, Object> holder = Json.asObject(parsed);
            Object inner = holder.get("items");
            raw = inner instanceof List ? Json.asArray(inner) : Collections.emptyList();
        }
        for (Object entry : raw) {
            Map<String, Object> row = Json.asObject(entry);
            if ("course".equals(kind)) {
                insertCourse(uid, row);
            } else if ("task".equals(kind)) {
                insertTask(uid, row);
            } else {
                insertPlan(uid, row);
            }
        }
        if (!raw.isEmpty()) {
            System.out.println("已迁移 " + file.getFileName() + "：" + raw.size() + " 条");
        }
    }

    // ---------- 工具方法 ----------

    private void update(String sql, Object... params) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, params);
            statement.executeUpdate();
        }
    }

    private List<Map<String, Object>> query(String sql, Object... params) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, params);
            try (ResultSet resultSet = statement.executeQuery()) {
                int columns = resultSet.getMetaData().getColumnCount();
                while (resultSet.next()) {
                    Map<String, Object> row = Json.obj();
                    for (int i = 1; i <= columns; i++) {
                        row.put(resultSet.getMetaData().getColumnLabel(i), resultSet.getObject(i));
                    }
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    private static void bind(PreparedStatement statement, Object... params) throws Exception {
        for (int i = 0; i < params.length; i++) {
            statement.setObject(i + 1, params[i]);
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int number(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private static String now() {
        return LocalDateTime.now().format(TIME);
    }

    private static String randomHex(int bytes) {
        byte[] value = new byte[bytes];
        RANDOM.nextBytes(value);
        return bytesToHex(value);
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder();
        for (byte b : bytes) {
            builder.append(String.format("%02x", b));
        }
        return builder.toString();
    }

    private static byte[] hexToBytes(String hex) {
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    private static String hash(String password, String salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), hexToBytes(salt), 120000, 256);
        try {
            return bytesToHex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded());
        } finally {
            spec.clearPassword();
        }
    }

    private static boolean constantEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    /** 供测试与诊断使用：列出已落地的关系表。 */
    public synchronized List<String> tables() {
        try {
            List<Map<String, Object>> rows = query(
                    "select name from sqlite_master where type='table' and name not like 'sqlite_%' order by name");
            List<String> names = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                names.add(text(row.get("name")));
            }
            return names;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public synchronized int rowCount(String table) {
        if (!Arrays.asList("users", "sessions", "courses", "tasks", "plans", "plan_items",
                "conversations", "messages", "tool_traces").contains(table)) {
            return -1;
        }
        try {
            List<Map<String, Object>> rows = query("select count(*) as n from " + table);
            return rows.isEmpty() ? 0 : number(rows.get(0).get("n"));
        } catch (Exception e) {
            return -1;
        }
    }
}
