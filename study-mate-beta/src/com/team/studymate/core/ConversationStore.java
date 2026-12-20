package com.team.studymate.core;

import com.team.studymate.llm.ChatMessage;
import com.team.studymate.store.Database;
import com.team.studymate.util.Json;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 多轮对话记忆。消息、会话标题与工具轨迹全部落在 SQLite 关系表里，
 * 切换会话或服务重启后都能完整还原。
 */
public class ConversationStore {

    private final int windowSize;
    private final Database database;

    public ConversationStore(int windowSize, Database database) {
        this.windowSize = windowSize;
        this.database = database;
    }

    /** 数据已在库里，启动时无需额外加载；保留方法是为了兼容原有装配流程。 */
    public void load() {
        // no-op
    }

    /** 给模型用的上下文：最近若干条纯文本消息。 */
    public synchronized List<ChatMessage> history(String conversationId) {
        List<ChatMessage> result = new ArrayList<>();
        for (Map<String, Object> row : database.messages(conversationId)) {
            String role = Json.text(row, "role", "user");
            if (!"user".equals(role) && !"assistant".equals(role)) {
                continue;
            }
            String content = Json.text(row, "content", "");
            result.add("assistant".equals(role) ? ChatMessage.assistant(content) : ChatMessage.user(content));
        }
        while (result.size() > windowSize) {
            result.remove(0);
        }
        return Collections.unmodifiableList(result);
    }

    public synchronized void append(String conversationId, ChatMessage... messages) {
        database.ensureConversation(conversationId);
        for (ChatMessage message : messages) {
            if (message.role() == ChatMessage.Role.SYSTEM || message.role() == ChatMessage.Role.TOOL) {
                continue;
            }
            String role = message.role() == ChatMessage.Role.USER ? "user" : "assistant";
            database.appendMessage(conversationId, role, message.content());
        }
    }

    public synchronized void clear(String conversationId) {
        database.clearConversation(conversationId);
    }

    public synchronized List<String> conversationIds() {
        List<String> ids = new ArrayList<>();
        for (Map<String, Object> row : database.conversations()) {
            ids.add(Json.text(row, "id"));
        }
        return ids;
    }

    /** 会话列表：带自动生成的标题与最后活动时间。 */
    public List<Map<String, Object>> conversations() {
        return database.conversations();
    }

    public List<Map<String, Object>> search(String keyword) {
        return database.searchConversations(keyword);
    }

    /** 第一次发消息时按首句内容生成会话名，而不是显示随机 ID。 */
    public void nameIfNew(String conversationId, String firstMessage) {
        database.ensureConversation(conversationId);
        if (database.messageCount(conversationId) <= 2
                && "新会话".equals(database.conversationTitle(conversationId))) {
            database.renameConversation(conversationId, TitleGenerator.from(firstMessage));
        }
    }

    public String title(String conversationId) {
        return database.conversationTitle(conversationId);
    }

    public void rename(String conversationId, String title) {
        if (title == null || title.trim().isEmpty()) {
            return;
        }
        database.ensureConversation(conversationId);
        database.renameConversation(conversationId, title.trim());
    }

    /** 一轮对话里用到的工具逐行落盘，切换会话后仍可展开查看。 */
    public void appendTrace(String conversationId, List<String> lines) {
        if (lines == null) {
            return;
        }
        for (String line : lines) {
            database.appendTrace(conversationId, line);
        }
    }

    public List<Map<String, Object>> traces(String conversationId) {
        return database.traces(conversationId);
    }

    /** 供前端还原聊天记录：按时间顺序给出文字消息。 */
    public List<Map<String, Object>> fullMessages(String conversationId) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : database.messages(conversationId)) {
            Map<String, Object> item = Json.obj();
            item.put("role", Json.text(row, "role", "user"));
            item.put("content", Json.text(row, "content", ""));
            item.put("createdAt", Json.text(row, "createdAt", ""));
            result.add(item);
        }
        return result;
    }
}
