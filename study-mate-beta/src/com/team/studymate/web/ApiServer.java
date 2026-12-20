package com.team.studymate.web;

import com.team.studymate.core.AgentEngine;
import com.team.studymate.core.ConversationStore;
import com.team.studymate.llm.ChatMessage;
import com.team.studymate.llm.LlmClient;
import com.team.studymate.mcp.McpServer;
import com.team.studymate.model.Course;
import com.team.studymate.model.StudyPlan;
import com.team.studymate.model.Task;
import com.team.studymate.store.Database;
import com.team.studymate.store.StudyData;
import com.team.studymate.tools.Tool;
import com.team.studymate.tools.ToolRegistry;
import com.team.studymate.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

/**
 * 基于 JDK 内置 HttpServer 的接口层。所有业务请求先按登录凭证切换账户，
 * 课程、任务、计划与会话因此按账户隔离。
 */
public class ApiServer {

    private final AgentEngine engine;
    private final ToolRegistry registry;
    private final ConversationStore store;
    private final McpServer mcpServer;
    private final LlmClient llmClient;
    private final StudyData data;
    private final Path webRoot;
    private final Database database;

    public ApiServer(AgentEngine engine, ToolRegistry registry, ConversationStore store,
                     McpServer mcpServer, LlmClient llmClient, StudyData data, Path webRoot,
                     Database database) {
        this.engine = engine;
        this.registry = registry;
        this.store = store;
        this.mcpServer = mcpServer;
        this.llmClient = llmClient;
        this.data = data;
        this.webRoot = webRoot;
        this.database = database;
    }

    public void start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", exchange -> withUser(exchange, this::handleStatic));
        server.createContext("/api/auth/register", exchange -> withUser(exchange, this::handleRegister));
        server.createContext("/api/auth/login", exchange -> withUser(exchange, this::handleLogin));
        server.createContext("/api/auth/me", exchange -> withUser(exchange, this::handleMe));
        server.createContext("/api/auth/logout", exchange -> withUser(exchange, this::handleLogout));
        server.createContext("/api/chat", exchange -> withUser(exchange, this::handleChat));
        server.createContext("/api/tools", exchange -> withUser(exchange, this::handleTools));
        server.createContext("/api/board", exchange -> withUser(exchange, this::handleBoard));
        server.createContext("/api/conversations", exchange -> withUser(exchange, this::handleConversations));
        server.createContext("/api/conversations/search", exchange -> withUser(exchange, this::handleSearch));
        server.createContext("/api/conversations/rename", exchange -> withUser(exchange, this::handleRename));
        server.createContext("/api/history", exchange -> withUser(exchange, this::handleHistory));
        server.createContext("/api/plans/delete", exchange -> withUser(exchange, this::handleDeletePlan));
        server.createContext("/api/plans/item", exchange -> withUser(exchange, this::handlePlanItem));
        server.createContext("/api/courses/update", exchange -> withUser(exchange, this::handleUpdateCourse));
        server.createContext("/api/courses/delete", exchange -> withUser(exchange, this::handleDeleteCourse));
        server.createContext("/api/reset", exchange -> withUser(exchange, this::handleReset));
        server.createContext("/mcp", exchange -> withUser(exchange, this::handleMcp));
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("学伴已启动：http://localhost:" + port);
        System.out.println("当前模型：" + llmClient.describe());
    }

    private interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }

    /** 每次请求按 token 切换当前账户；没有凭证时落到 guest，原有演示入口不受影响。 */
    private void withUser(HttpExchange exchange, Handler handler) throws IOException {
        String token = tokenOf(exchange);
        String user = database.userForToken(token);
        database.setUser(user == null ? Database.GUEST : user);
        try {
            handler.handle(exchange);
        } finally {
            database.clearUser();
        }
    }

    private String tokenOf(HttpExchange exchange) {
        String token = exchange.getRequestHeaders().getFirst("X-Mate-Token");
        if (token == null || token.trim().isEmpty()) {
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            if (authorization != null && authorization.startsWith("Bearer ")) {
                token = authorization.substring(7);
            }
        }
        if (token == null || token.trim().isEmpty()) {
            token = queryParam(exchange.getRequestURI().getRawQuery(), "t");
        }
        return token == null ? "" : token.trim();
    }

    // ---------- 账户 ----------

    private void handleRegister(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"ok\":false,\"error\":\"仅支持 POST\"}");
            return;
        }
        Map<String, Object> body = readBody(exchange);
        String username = Json.text(body, "username", "").trim();
        String password = Json.text(body, "password", "");
        if (!database.register(username, password)) {
            sendJson(exchange, 400, "{\"ok\":false,\"error\":\"用户名不可用，或密码少于 4 位\"}");
            return;
        }
        String token = database.issueToken(username);
        Map<String, Object> response = Json.obj();
        response.put("ok", true);
        response.put("username", username);
        response.put("token", token);
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleLogin(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"ok\":false,\"error\":\"仅支持 POST\"}");
            return;
        }
        Map<String, Object> body = readBody(exchange);
        String username = database.authenticate(Json.text(body, "username", ""),
                Json.text(body, "password", ""));
        if (username == null) {
            sendJson(exchange, 401, "{\"ok\":false,\"error\":\"用户名或密码不正确\"}");
            return;
        }
        String token = database.issueToken(username);
        Map<String, Object> response = Json.obj();
        response.put("ok", true);
        response.put("username", username);
        response.put("token", token);
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleMe(HttpExchange exchange) throws IOException {
        Map<String, Object> response = Json.obj();
        response.put("username", database.currentUser());
        response.put("guest", Database.GUEST.equals(database.currentUser()));
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleLogout(HttpExchange exchange) throws IOException {
        String token = tokenOf(exchange);
        database.revokeToken(token);
        sendJson(exchange, 200, "{\"ok\":true}");
    }

    // ---------- 对话与会话 ----------

    private void handleChat(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"仅支持 POST\"}");
            return;
        }
        Map<String, Object> body = readBody(exchange);
        String conversationId = Json.text(body, "conversationId");
        if (conversationId == null || conversationId.isEmpty()) {
            conversationId = UUID.randomUUID().toString().substring(0, 8);
        }
        String message = Json.text(body, "message", "");
        store.nameIfNew(conversationId, message);
        AgentEngine.AgentResult result = engine.chat(conversationId, message);
        store.appendTrace(conversationId, result.trace());
        Map<String, Object> response = Json.obj();
        response.put("conversationId", conversationId);
        response.put("title", store.title(conversationId));
        response.put("reply", result.reply());
        response.put("trace", result.trace());
        response.put("toolsUsed", result.toolsUsed());
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleConversations(HttpExchange exchange) throws IOException {
        Map<String, Object> response = Json.obj();
        response.put("conversations", store.conversations());
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleSearch(HttpExchange exchange) throws IOException {
        String keyword = queryParam(exchange.getRequestURI().getRawQuery(), "q");
        Map<String, Object> response = Json.obj();
        response.put("conversations", store.search(keyword == null ? "" : keyword));
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleRename(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"ok\":false,\"error\":\"仅支持 POST\"}");
            return;
        }
        Map<String, Object> body = readBody(exchange);
        String id = Json.text(body, "id", "");
        if (id.isEmpty()) {
            sendJson(exchange, 400, "{\"ok\":false,\"error\":\"缺少会话 id\"}");
            return;
        }
        store.rename(id, Json.text(body, "title", ""));
        sendJson(exchange, 200, "{\"ok\":true,\"title\":\"" + escape(store.title(id)) + "\"}");
    }

    /** 还原某个会话的文字消息与工具调用轨迹。 */
    private void handleHistory(HttpExchange exchange) throws IOException {
        String id = queryParam(exchange.getRequestURI().getRawQuery(), "id");
        Map<String, Object> response = Json.obj();
        response.put("conversationId", id == null ? "" : id);
        if (id == null || id.isEmpty()) {
            response.put("title", "新会话");
            response.put("messages", new ArrayList<Object>());
            response.put("traces", new ArrayList<Object>());
            sendJson(exchange, 200, Json.write(response));
            return;
        }
        List<Object> messages = new ArrayList<>();
        for (Map<String, Object> row : store.fullMessages(id)) {
            Map<String, Object> item = Json.obj();
            item.put("role", Json.text(row, "role", "user"));
            item.put("content", Json.text(row, "content", ""));
            messages.add(item);
        }
        List<Object> traces = new ArrayList<>();
        for (Map<String, Object> row : store.traces(id)) {
            traces.add(Json.text(row, "line", ""));
        }
        response.put("title", store.title(id));
        response.put("messages", messages);
        response.put("traces", traces);
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleReset(HttpExchange exchange) throws IOException {
        Map<String, Object> body = readBody(exchange);
        store.clear(Json.text(body, "conversationId", ""));
        sendJson(exchange, 200, "{\"ok\":true}");
    }

    // ---------- 面板数据 ----------

    private void handleBoard(HttpExchange exchange) throws IOException {
        List<Object> courses = new ArrayList<>();
        for (Course course : data.courses()) {
            courses.add(course.toMap());
        }
        List<Object> tasks = new ArrayList<>();
        for (Task task : data.tasks()) {
            tasks.add(task.toMap());
        }
        List<Object> plans = new ArrayList<>();
        for (StudyPlan plan : data.plans()) {
            plans.add(plan.toMap());
        }
        Map<String, Object> response = Json.obj();
        response.put("courses", courses);
        response.put("tasks", tasks);
        response.put("plans", plans);
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleTools(HttpExchange exchange) throws IOException {
        List<Object> tools = new ArrayList<>();
        for (Tool tool : registry.all()) {
            Map<String, Object> item = Json.obj();
            item.put("name", tool.name());
            item.put("description", tool.description());
            tools.add(item);
        }
        Map<String, Object> response = Json.obj();
        response.put("tools", tools);
        response.put("model", llmClient.describe());
        sendJson(exchange, 200, Json.write(response));
    }

    /** 今日计划项的完成、取消完成、顺延与改内容，不必在对话里说。 */
    private void handlePlanItem(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"ok\":false,\"error\":\"仅支持 POST\"}");
            return;
        }
        Map<String, Object> body = readBody(exchange);
        List<StudyPlan> plans = data.plans();
        StudyPlan target = null;
        String id = Json.text(body, "planId", "");
        if (!id.isEmpty()) {
            for (StudyPlan plan : plans) {
                if (id.equals(plan.id())) {
                    target = plan;
                    break;
                }
            }
        }
        if (target == null && !plans.isEmpty()) {
            int index = parseInt(Json.text(body, "index", "1"), 1) - 1;
            if (index >= 0 && index < plans.size()) {
                target = plans.get(index);
            }
        }
        if (target == null) {
            sendJson(exchange, 404, "{\"ok\":false,\"error\":\"计划不存在\"}");
            return;
        }
        String date = Json.text(body, "date", "");
        if (date.isEmpty()) {
            date = LocalDate.now().toString();
        }
        StudyPlan.PlanItem item = null;
        int found = -1;
        for (int i = 0; i < target.items().size(); i++) {
            if (date.equals(target.items().get(i).date())) {
                item = target.items().get(i);
                found = i;
                break;
            }
        }
        if (item == null) {
            sendJson(exchange, 404, "{\"ok\":false,\"error\":\"该日期没有学习项\"}");
            return;
        }
        String action = Json.text(body, "action", "done");
        String message;
        if ("postpone".equals(action)) {
            for (int i = found; i < target.items().size(); i++) {
                StudyPlan.PlanItem current = target.items().get(i);
                current.setDate(nextDay(current.date()));
            }
            message = "已整体顺延一天";
        } else if ("content".equals(action)) {
            String content = Json.text(body, "content", "").trim();
            if (content.isEmpty()) {
                sendJson(exchange, 400, "{\"ok\":false,\"error\":\"新的学习内容不能为空\"}");
                return;
            }
            item.setContent(content);
            message = "已改写学习内容";
        } else if ("undo".equals(action)) {
            item.setDone(false);
            message = "已取消完成标记";
        } else {
            item.setDone(true);
            message = "已标记为完成";
        }
        data.savePlans();
        Map<String, Object> response = Json.obj();
        response.put("ok", true);
        response.put("message", message);
        response.put("progress", target.progress());
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleDeletePlan(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"仅支持 POST\"}");
            return;
        }
        Map<String, Object> body = readBody(exchange);
        String id = Json.text(body, "id", "");
        String indexText = Json.text(body, "index", "");
        List<StudyPlan> plans = data.plans();
        StudyPlan target = null;
        if (!id.isEmpty()) {
            for (StudyPlan plan : plans) {
                if (id.equals(plan.id())) {
                    target = plan;
                    break;
                }
            }
        }
        if (target == null && !indexText.isEmpty()) {
            int index = parseInt(indexText, 1) - 1;
            if (index >= 0 && index < plans.size()) {
                target = plans.get(index);
            }
        }
        if (target == null) {
            sendJson(exchange, 404, "{\"ok\":false,\"error\":\"计划不存在或已被删除\"}");
            return;
        }
        data.removePlan(target);
        sendJson(exchange, 200, "{\"ok\":true}");
    }

    private Course findCourse(String id, String indexText) {
        List<Course> courses = new ArrayList<>(data.courses());
        courses.sort((a, b) -> {
            int day = Integer.compare(a.dayOfWeek(), b.dayOfWeek());
            return day != 0 ? day : String.valueOf(a.startTime()).compareTo(String.valueOf(b.startTime()));
        });
        if (id != null && !id.isEmpty()) {
            for (Course course : courses) {
                if (id.equals(course.id())) {
                    return course;
                }
            }
        }
        if (indexText != null && !indexText.trim().isEmpty()) {
            int index = parseInt(indexText, 1) - 1;
            return index >= 0 && index < courses.size() ? courses.get(index) : null;
        }
        return null;
    }

    private void handleUpdateCourse(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"ok\":false,\"error\":\"仅支持 POST\"}");
            return;
        }
        Map<String, Object> body = readBody(exchange);
        Course target = findCourse(Json.text(body, "id", ""), Json.text(body, "index", ""));
        if (target == null) {
            sendJson(exchange, 404, "{\"ok\":false,\"error\":\"课程不存在或已被删除\"}");
            return;
        }
        if (body.containsKey("name")) {
            String value = Json.text(body, "name", "").trim();
            if (value.isEmpty()) {
                sendJson(exchange, 400, "{\"ok\":false,\"error\":\"课程名称不能为空\"}");
                return;
            }
            target.setName(value);
        }
        if (body.containsKey("dayOfWeek")) {
            int value = parseInt(Json.text(body, "dayOfWeek", ""), 0);
            if (value < 1 || value > 7) {
                sendJson(exchange, 400, "{\"ok\":false,\"error\":\"星期几需要在 1 到 7 之间\"}");
                return;
            }
            target.setDayOfWeek(value);
        }
        for (String key : new String[]{"startTime", "endTime"}) {
            if (body.containsKey(key)) {
                String value = Json.text(body, key, "").trim();
                if (!value.matches("\\d{1,2}:\\d{2}")) {
                    sendJson(exchange, 400, "{\"ok\":false,\"error\":\"时间格式应为 HH:mm\"}");
                    return;
                }
                if (key.equals("startTime")) {
                    target.setStartTime(value);
                } else {
                    target.setEndTime(value);
                }
            }
        }
        if (body.containsKey("location")) {
            target.setLocation(Json.text(body, "location", "").trim());
        }
        if (body.containsKey("teacher")) {
            target.setTeacher(Json.text(body, "teacher", "").trim());
        }
        data.saveCourses();
        Map<String, Object> response = Json.obj();
        response.put("ok", true);
        response.put("course", target.toMap());
        sendJson(exchange, 200, Json.write(response));
    }

    private void handleDeleteCourse(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"ok\":false,\"error\":\"仅支持 POST\"}");
            return;
        }
        Map<String, Object> body = readBody(exchange);
        Course target = findCourse(Json.text(body, "id", ""), Json.text(body, "index", ""));
        if (target == null) {
            sendJson(exchange, 404, "{\"ok\":false,\"error\":\"课程不存在或已被删除\"}");
            return;
        }
        data.removeCourse(target);
        sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleMcp(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"仅支持 POST\"}");
            return;
        }
        String body = new String(readBytes(exchange), StandardCharsets.UTF_8);
        String response = mcpServer.handle(body);
        if (response == null) {
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
            return;
        }
        sendJson(exchange, 200, response);
    }

    // ---------- 静态资源与工具方法 ----------

    private void handleStatic(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/") || path.isEmpty()) {
            path = "/index.html";
        }
        Path target = webRoot.resolve(path.substring(1)).normalize();
        if (!target.startsWith(webRoot) || !Files.isRegularFile(target)) {
            sendJson(exchange, 404, "{\"error\":\"资源不存在\"}");
            return;
        }
        byte[] bytes = Files.readAllBytes(target);
        exchange.getResponseHeaders().add("Content-Type", contentType(target.getFileName().toString()));
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String contentType(String fileName) {
        if (fileName.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (fileName.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (fileName.endsWith(".js")) {
            return "application/javascript; charset=utf-8";
        }
        if (fileName.endsWith(".svg")) {
            return "image/svg+xml";
        }
        return "application/octet-stream";
    }

    private static String queryParam(String rawQuery, String key) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return null;
        }
        for (String pair : rawQuery.split("&")) {
            int separator = pair.indexOf('=');
            String name = separator < 0 ? pair : pair.substring(0, separator);
            if (!key.equals(name)) {
                continue;
            }
            String value = separator < 0 ? "" : pair.substring(separator + 1);
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        }
        return null;
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String nextDay(String date) {
        try {
            return LocalDate.parse(date).plusDays(1).toString();
        } catch (Exception e) {
            return date;
        }
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static Map<String, Object> readBody(HttpExchange exchange) throws IOException {
        String text = new String(readBytes(exchange), StandardCharsets.UTF_8);
        if (text.trim().isEmpty()) {
            return Json.obj();
        }
        return Json.asObject(Json.parse(text));
    }

    private static byte[] readBytes(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int length;
            while ((length = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, length);
            }
            return buffer.toByteArray();
        }
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type, X-Mate-Token");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET,POST,OPTIONS");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
