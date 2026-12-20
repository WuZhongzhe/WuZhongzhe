package com.team.studymate;

import com.team.studymate.core.AgentEngine;
import com.team.studymate.core.ConversationStore;
import com.team.studymate.core.Settings;
import com.team.studymate.llm.LlmClient;
import com.team.studymate.llm.OpenAiCompatibleClient;
import com.team.studymate.llm.RuleBasedLlmClient;
import com.team.studymate.mcp.McpServer;
import com.team.studymate.store.Database;
import com.team.studymate.store.StudyData;
import com.team.studymate.tools.MathTools;
import com.team.studymate.tools.StudyTools;
import com.team.studymate.tools.SystemTools;
import com.team.studymate.tools.Tool;
import com.team.studymate.tools.ToolRegistry;
import com.team.studymate.web.ApiServer;

import java.nio.file.Files;

/**
 * 启动类：装配数据库、工具、模型客户端、记忆与接口服务。
 */
public class Main {

    public static void main(String[] args) throws Exception {
        Settings settings = new Settings();
        Files.createDirectories(settings.workspace());

        Database database = new Database(settings.workspace(), settings.dbPath());
        StudyData data = new StudyData(database);

        ToolRegistry registry = new ToolRegistry();
        registerAll(registry, new StudyTools(data, settings.workspace()).tools());
        registerAll(registry, new MathTools().tools());
        registerAll(registry, new SystemTools().tools());

        LlmClient llmClient = settings.offline()
                ? new RuleBasedLlmClient()
                : new OpenAiCompatibleClient(settings.baseUrl(), settings.apiKey(),
                settings.model(), settings.temperature());

        ConversationStore store = new ConversationStore(settings.memoryWindow(), database);
        store.load();

        AgentEngine engine = new AgentEngine(llmClient, registry, store, settings.maxToolRounds());
        McpServer mcpServer = new McpServer(registry, "study-mate", "1.1.0-beta");

        System.out.println("工作区目录：" + settings.workspace());
        System.out.println("已注册工具：" + registry.all().size() + " 个");
        if (settings.offline()) {
            System.out.println("未检测到 API Key，已启用离线规则模式（工具仍会真实执行）");
        }

        int port = settings.port();
        new ApiServer(engine, registry, store, mcpServer, llmClient, data,
                settings.webRoot(), database).start(port);

        if (!"1".equals(System.getenv("AGENT_NO_BROWSER"))) {
            openBrowser(port);
        }
    }

    /** 在系统默认浏览器中打开应用首页，失败时静默忽略。 */
    private static void openBrowser(int port) {
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            return;
        }
        try {
            java.awt.Desktop desktop = java.awt.Desktop.getDesktop();
            if (desktop.isSupported(java.awt.Desktop.Action.BROWSE)) {
                desktop.browse(new java.net.URI("http://localhost:" + port + "/"));
            }
        } catch (Throwable ignored) {
            // 浏览器打不开不影响服务本身
        }
    }

    private static void registerAll(ToolRegistry registry, Iterable<Tool> tools) {
        for (Tool tool : tools) {
            registry.register(tool);
        }
    }
}
