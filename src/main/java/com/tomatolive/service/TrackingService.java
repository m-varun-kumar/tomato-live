
package com.tomatolive.service;

import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
public class TrackingService {

    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>>
            emitters = new ConcurrentHashMap<>();

    public SseEmitter subscribe(Long orderId) {
        SseEmitter emitter = new SseEmitter(0L);

        emitters.computeIfAbsent(
                orderId,
                id -> new CopyOnWriteArrayList<>()
        ).add(emitter);

        emitter.onCompletion(() -> remove(orderId, emitter));
        emitter.onTimeout(() -> remove(orderId, emitter));
        emitter.onError(error -> remove(orderId, emitter));

        return emitter;
    }

    public void sendUpdate(Long orderId, Object data) {
        List<SseEmitter> subscribers = emitters.get(orderId);

        if (subscribers == null) {
            return;
        }

        for (SseEmitter emitter : subscribers) {
            try {
                emitter.send(
                        SseEmitter.event()
                                .name("tracking-update")
                                .data(data)
                );
            } catch (IOException exception) {
                emitter.completeWithError(exception);
                remove(orderId, emitter);
            }
        }
    }

    private void remove(Long orderId, SseEmitter emitter) {
        List<SseEmitter> subscribers = emitters.get(orderId);

        if (subscribers != null) {
            subscribers.remove(emitter);

            if (subscribers.isEmpty()) {
                emitters.remove(orderId, subscribers);
            }
        }
    }
}
