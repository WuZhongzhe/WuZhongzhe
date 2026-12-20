package com.team.studymate.core;

import com.team.studymate.llm.ChatMessage;
import com.team.studymate.llm.LlmClient;
import com.team.studymate.llm.LlmResponse;
import com.team.studymate.llm.ToolCall;
import com.team.studymate.tools.ToolRegistry;
import com.team.studymate.util.ClassSchedule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 智能体核心：把「理解意图」和「执行动作」串成一个可循环的决策过程。
 *
 * <p>流程为：组装上下文 → 请求模型 → 若模型要求调用工具则执行并把结果回灌 →
 * 再次请求模型，直到模型给出最终回复或达到最大轮数。
 */
public class AgentEngine {

    private static final String DEFAULT_SYSTEM_PROMPT = String.join("\n", Arrays.asList(
            "你是「学伴」——一个面向大学生的智能学业助手，运行在本地 Java 智能体框架上。",
            "你可以调用工具完成真实操作：维护课表、记录任务与 DDL、把学习目标拆解成逐日计划、给出今日安排建议、导出学习报告。",
            "原则：",
            "1. 需要真实数据或产生实际操作时必须调用工具，不要凭空编造课表、任务或计划；",
            "2. 用户说出「几号前要做什么」「帮我复习某门课」这类目标时，主动调用 create_plan 拆解成逐日安排；",
            "3. 用简洁的中文回答，用 Markdown 组织内容，重要的日期与任务用列表列出；",
            "4. 如果用户的要求不够明确（例如没说截止日期），先用一句话确认再执行；",
            "5. 用户说「删除计划」「清空所有计划」时调用 remove_plan，绝不要反过来生成新计划；",
            "6. 课表支持修改与删除：改课程名、星期、时间或地点用 update_course，删除用 remove_course，不要重复添加一条新课；",
            "7. 用户说「顺延今天」「今天的学习项改到明天」「把今天的内容改成…」时调用 update_plan_item，不要新建计划；",
            "8. 历史消息、会话标题与工具调用轨迹都会完整保存，不要编造没有实际执行过的工具调用；",
            "9. 用户说「第一二节」「第 3-4 节」「第 11 节」这类节次时，除非句子里已给出明确的 HH:mm 时间段，"
                    + "一律按学校 12 节时间表换算成起止时间：取首节的开始、末节的结束。"
                    + "例如「第一二节」是 08:30-10:05。「上午」「下午」只是模糊时段，不算特别说明。"
                    + "完整表：" + ClassSchedule.table() + "。改课时同样适用。"));

    private final LlmClient llmClient;
    private final ToolRegistry registry;
    private final ConversationStore store;
    private final String systemPrompt;
    private final int maxToolRounds;

    public AgentEngine(LlmClient llmClient, ToolRegistry registry, ConversationStore store, int maxToolRounds) {
        this(llmClient, registry, store, DEFAULT_SYSTEM_PROMPT, maxToolRounds);
    }

    public AgentEngine(LlmClient llmClient, ToolRegistry registry, ConversationStore store,
                       String systemPrompt, int maxToolRounds) {
        this.llmClient = llmClient;
        this.registry = registry;
        this.store = store;
        this.systemPrompt = systemPrompt;
        this.maxToolRounds = maxToolRounds;
    }

    /** 执行一次用户对话，返回最终回复与执行轨迹。 */
    public AgentResult chat(String conversationId, String userMessage) {
        List<String> trace = new ArrayList<>();
        List<String> toolsUsed = new ArrayList<>();
        List<ChatMessage> working = new ArrayList<>();
        working.add(ChatMessage.system(systemPrompt));
        working.addAll(store.history(conversationId));
        ChatMessage userChat = ChatMessage.user(userMessage);
        working.add(userChat);

        List<Object> tools = registry.toRequestTools();
        String reply = "";
        try {
            for (int round = 0; round <= maxToolRounds; round++) {
                LlmResponse response = llmClient.chat(working, tools);
                if (!response.hasToolCalls()) {
                    reply = response.content();
                    break;
                }
                working.add(ChatMessage.assistantWithCalls(response.content(), response.toolCalls()));
                for (ToolCall call : response.toolCalls()) {
                    String result = registry.execute(call.name(), call.arguments());
                    toolsUsed.add(call.name());
                    trace.add(describeCall(call, result));
                    working.add(ChatMessage.toolResult(call.id(), call.name(), result));
                }
                if (round == maxToolRounds) {
                    reply = "已达到单轮最大工具调用次数，下面是已获得的结果：\n" + lastToolResults(working);
                }
            }
        } catch (Exception e) {
            reply = "调用模型失败：" + e.getMessage();
            trace.add("模型调用异常：" + e.getMessage());
        }

        if (reply == null || reply.isEmpty()) {
            reply = "（模型没有返回内容）";
        }
        store.append(conversationId, userChat, ChatMessage.assistant(reply));
        return new AgentResult(reply, trace, toolsUsed);
    }

    private static String describeCall(ToolCall call, String result) {
        String preview = result.length() > 300 ? result.substring(0, 300) + "…" : result;
        return "调用 " + call.name() + " 参数 " + call.arguments() + " → " + preview;
    }

    private static String lastToolResults(List<ChatMessage> messages) {
        StringBuilder sb = new StringBuilder();
        for (ChatMessage message : messages) {
            if (message.role() == ChatMessage.Role.TOOL) {
                sb.append(message.toolName()).append("：").append(message.content()).append("\n");
            }
        }
        return sb.toString().trim();
    }

    /** 一次对话的结果，包含回复、工具轨迹与用到的工具名。 */
    public static class AgentResult {

        private final String reply;
        private final List<String> trace;
        private final List<String> toolsUsed;

        AgentResult(String reply, List<String> trace, List<String> toolsUsed) {
            this.reply = reply;
            this.trace = trace;
            this.toolsUsed = toolsUsed;
        }

        public String reply() {
            return reply;
        }

        public List<String> trace() {
            return trace;
        }

        public List<String> toolsUsed() {
            return toolsUsed;
        }
    }
}
