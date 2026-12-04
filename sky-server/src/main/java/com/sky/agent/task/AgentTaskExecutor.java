package com.sky.agent.task;

import com.sky.agent.graph.MealPlanGraph;
import com.sky.agent.state.MealPlanState;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Agent 任务异步执行器
 *
 * 单独拆成一个 Bean 的原因：Spring 的 @Async 基于代理实现。
 * 如果异步方法和调用方写在同一个类里（同类自调用），调用不会经过代理，
 * 注解等于没写，任务仍会在 Tomcat 请求线程里同步跑完。
 */
@Slf4j
@Component
public class AgentTaskExecutor {

    @Autowired
    private MealPlanGraph mealPlanGraph;

    /**
     * 在独立线程执行 Agent 流程，结果直接写回 task 对象。
     * @param task 由 AgentTaskService 创建并已放入任务表的对象
     */
    @Async("agentAsyncExecutor")
    public void execute(AgentTask task) {
        String taskId = task.getTaskId();

        task.setStatus(AgentTask.Status.RUNNING);//真正开始执行工单
        log.info("[AgentTask] 任务开始执行: {}, 线程: {}", taskId, Thread.currentThread().getName());

        long start = System.currentTimeMillis();
        try {
            MealPlanState result = mealPlanGraph.execute(task.getUserInput());  // 跑图，约10秒

            // 先写数据、最后改状态：轮询线程看到终态时，结果已经齐全
            task.setResult(result.getFinalPlan());//把工单2的方案写回工单1
            task.setElapsedMs(System.currentTimeMillis() - start);
            task.setFinishTime(LocalDateTime.now());
            task.setStatus(AgentTask.Status.COMPLETED);//最后才改状态，轮询线程看到 COMPLETED 的那一刻，方案一定已经写好了，不会读到半截。盖上"COMPLETED"章即结束



            log.info("[AgentTask] 任务完成: {}，耗时 {}ms", taskId, task.getElapsedMs());
        } catch (Exception e) {
            log.error("[AgentTask] 任务失败: {}", taskId, e);

            task.setError(e.getMessage());
            task.setElapsedMs(System.currentTimeMillis() - start);
            task.setFinishTime(LocalDateTime.now());
            task.setStatus(AgentTask.Status.FAILED);
        }
    }
}
