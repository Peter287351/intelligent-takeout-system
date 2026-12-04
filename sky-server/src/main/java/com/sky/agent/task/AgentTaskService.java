package com.sky.agent.task;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 异步任务服务
 * 提交任务后立即返回 taskId，通过轮询获取结果
 */
@Slf4j
@Service
public class AgentTaskService {

    @Autowired
    private AgentTaskExecutor agentTaskExecutor;

    /** 内存存储，后续可替换为 Redis */
    private final Map<String, AgentTask> tasks = new ConcurrentHashMap<>();

    /**
     * 提交异步任务，立即返回 taskId
     * 工单一：AgentTaskExecutor具体执行，制造完成直接返回结果（返回给 Controller 去拿 taskId）
     */
    public AgentTask submit(String userInput) {
        String taskId = UUID.randomUUID().toString().substring(0, 8);

        AgentTask task = AgentTask.builder()
                .taskId(taskId)
                .status(AgentTask.Status.PENDING)//排队等待干活
                .userInput(userInput)
                .createTime(LocalDateTime.now())
                .build();

        tasks.put(taskId, task);                // 贴公告板（ConcurrentHashMap）
        log.info("[AgentTask] 任务已创建: {}，输入: {}", taskId, userInput);

        //甩给后台：必须通过另一个 Bean 调用，@Async 才会经过 Spring 代理生效。跨 Bean → 代理 → 丢进线程池 → 立刻返回
        agentTaskExecutor.execute(task);        // 甩给后台 ← 异步开关在这一行
        //返回的是一张刚建好、还没结果的工单。
        return task;
    }

    /**
     * 查询任务状态
     */
    public AgentTask query(String taskId) {
        return tasks.get(taskId);
    }

    /**
     * 清理过期任务（超过 30 分钟）
     */
    public void cleanExpired() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(30);
        tasks.entrySet().removeIf(entry -> {
            AgentTask task = entry.getValue();
            return task.getCreateTime() != null && task.getCreateTime().isBefore(threshold);
        });
    }
}
