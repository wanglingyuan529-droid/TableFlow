package com.tableflow.web;

import com.tableflow.service.RestaurantChanged;
import jakarta.annotation.PreDestroy;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class RestaurantEventStream {

    private static final long HEARTBEAT_NANOS = Duration.ofSeconds(15).toNanos();
    private static final long RECONNECT_MILLIS = 1000;

    private final Set<SseEmitter> subscribers = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean changed = new AtomicBoolean();
    private final AtomicBoolean delivering = new AtomicBoolean();
    private final ExecutorService delivery = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("tableflow-sse").daemon().factory());
    private volatile long lastDelivery = System.nanoTime();

    SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L);
        emitter.onCompletion(() -> subscribers.remove(emitter));
        emitter.onError(error -> subscribers.remove(emitter));
        emitter.onTimeout(() -> {
            subscribers.remove(emitter);
            emitter.complete();
        });
        if (send(emitter, SseEmitter.event().name("ready").reconnectTime(RECONNECT_MILLIS)
                .data("{}", MediaType.TEXT_PLAIN))) {
            subscribers.add(emitter);
        } else {
            emitter.complete();
        }
        return emitter;
    }

    @TransactionalEventListener
    public void afterCommit(RestaurantChanged event) {
        changed.set(true);
    }

    @Scheduled(fixedDelay = 150)
    public void flushChanges() {
        if (!changed.get() && System.nanoTime() - lastDelivery < HEARTBEAT_NANOS) {
            return;
        }
        if (!delivering.compareAndSet(false, true)) {
            return;
        }
        try {
            delivery.execute(() -> {
                // 只推送刷新信号。各页面通过原有接口读取自己有权查看的最新快照。
                String eventName = changed.getAndSet(false) ? "changed" : "ping";
                try {
                    for (SseEmitter subscriber : subscribers) {
                        send(subscriber, SseEmitter.event().name(eventName).data("{}", MediaType.TEXT_PLAIN));
                    }
                    lastDelivery = System.nanoTime();
                } finally {
                    delivering.set(false);
                }
            });
        } catch (RejectedExecutionException stopping) {
            delivering.set(false);
        }
    }

    private boolean send(SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
            return true;
        } catch (IOException | IllegalStateException disconnected) {
            // Servlet 容器会结束断开的异步请求。这里停止为它推送消息。
            subscribers.remove(emitter);
            return false;
        }
    }

    @PreDestroy
    public void stop() {
        delivery.shutdownNow();
        subscribers.forEach(SseEmitter::complete);
        subscribers.clear();
    }
}
