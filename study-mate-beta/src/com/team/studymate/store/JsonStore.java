package com.team.studymate.store;

import com.team.studymate.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 基于本地 JSON 文件的持久化基类。
 * 学习助手的数据量很小（课程、任务、计划各几十条），用文件存储即可，
 * 无需引入数据库，也方便直接查看与备份。
 */
public abstract class JsonStore<T> {

    private final Path file;
    private final List<T> cache = new ArrayList<>();
    private boolean loaded;

    protected JsonStore(Path file) {
        this.file = file;
    }

    /** 读取全部记录，首次调用时从磁盘加载。 */
    public synchronized List<T> all() {
        ensureLoaded();
        return new ArrayList<>(cache);
    }

    public synchronized void add(T item) {
        ensureLoaded();
        cache.add(item);
        save();
    }

    public synchronized void remove(T item) {
        ensureLoaded();
        cache.remove(item);
        save();
    }

    public synchronized void update() {
        ensureLoaded();
        save();
    }

    public synchronized void clear() {
        cache.clear();
        loaded = true;
        save();
    }

    protected abstract T fromMap(java.util.Map<String, Object> map);

    protected abstract Object toMap(T item);

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (file == null || !Files.exists(file)) {
            return;
        }
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            if (text.trim().isEmpty()) {
                return;
            }
            for (Object raw : Json.asArray(Json.parse(text))) {
                cache.add(fromMap(Json.asObject(raw)));
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("加载数据失败 " + file.getFileName() + "：" + e.getMessage());
        }
    }

    private void save() {
        if (file == null) {
            return;
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            List<Object> payload = new ArrayList<>();
            for (T item : cache) {
                payload.add(toMap(item));
            }
            Files.write(file, Json.write(payload).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            System.err.println("保存数据失败 " + file.getFileName() + "：" + e.getMessage());
        }
    }
}
