package com.agenticsystemdesign.a2a.caterer.a2a;

import com.agenticsystemdesign.a2a.caterer.CatererHouse;
import com.agenticsystemdesign.a2a.caterer.task.SendOnce;
import com.agenticsystemdesign.a2a.caterer.task.TaskBook;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.events.InMemoryQueueManager;
import org.a2aproject.sdk.server.events.MainEventBus;
import org.a2aproject.sdk.server.events.MainEventBusProcessor;
import org.a2aproject.sdk.server.events.QueueManager;
import org.a2aproject.sdk.server.requesthandlers.DefaultRequestHandler;
import org.a2aproject.sdk.server.requesthandlers.RequestHandler;
import org.a2aproject.sdk.server.tasks.PushNotificationSender;
import org.a2aproject.sdk.server.tasks.TaskStore;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.transport.jsonrpc.handler.JSONRPCHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The server half of the A2A SDK, wired by hand: the SDK does this itself only under Quarkus. */
@Configuration(proxyBeanMethods = false)
class A2aConfig {

    @Bean
    AgentCard card(CatererHouse.Settings settings) {
        return CatererCard.at(settings.url());
    }

    @Bean
    MainEventBus eventBus() {
        return new MainEventBus();
    }

    @Bean
    QueueManager queues(TaskBook book, MainEventBus bus) {
        return new InMemoryQueueManager(book, bus);
    }

    /** Stores each event and then hands it to the streams. Spring calls its @PostConstruct and @PreDestroy methods. */
    @Bean
    MainEventBusProcessor events(MainEventBus bus, TaskBook book, QueueManager queues) {
        return new MainEventBusProcessor(bus, book, PushNotificationSender.NOOP, queues);
    }

    /** For agents and for the SDK's event consumers, which block while they wait: a thread for each is cheap here. */
    @Bean(destroyMethod = "shutdownNow")
    ExecutorService a2aThreads() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Bean
    JSONRPCHandler jsonRpc(AgentCard card, AgentExecutor agent, TaskBook book, QueueManager queues,
                           MainEventBusProcessor events, ExecutorService a2aThreads) {
        return handler(card, agent, book, book, queues, events, a2aThreads);
    }

    @Bean
    SendOnce sendOnce(JSONRPCHandler jsonRpc, TaskBook book) {
        return new SendOnce(jsonRpc, book);
    }

    /**
     * The request handler must not be a bean, although the SDK's guide makes it one: Spring would honour its
     * {@code @Inject} fields, which only a CDI container can fill, and the app wouldn't start.
     *
     * @param tasks the book itself, or in a test something in front of it
     */
    static JSONRPCHandler handler(AgentCard card, AgentExecutor agent, TaskStore tasks, TaskBook owners,
                                  QueueManager queues, MainEventBusProcessor events, ExecutorService threads) {
        RequestHandler requests = DefaultRequestHandler.builder().agentExecutor(agent).taskStore(tasks)
                .queueManager(queues).mainEventBusProcessor(events).executor(threads).eventConsumerExecutor(threads)
                .authorizationProvider(owners).pushNotificationsEnabled(false).build();
        return new JSONRPCHandler(card, requests, threads);
    }
}
