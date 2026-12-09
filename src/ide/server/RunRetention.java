package ide.server;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Predicate;

/**
 * Almacen acotado de ejecuciones en curso y recientes en memoria (expulsa solo entradas terminadas).
 */
final class RunRetention<T> {

    static final int MAX_RETAINED_RUNS = 50;

    private final ConcurrentHashMap<String, T> byId = new ConcurrentHashMap<>();
    private final ConcurrentLinkedDeque<String> order = new ConcurrentLinkedDeque<>();
    private final Predicate<T> isDone;

    RunRetention(Predicate<T> isDone) {
        this.isDone = Objects.requireNonNull(isDone, "isDone");
    }

    void register(String id, T run) {
        byId.put(id, run);
        order.addLast(id);
        while (order.size() > MAX_RETAINED_RUNS) {
            String oldest = order.pollFirst();
            if (oldest == null) {
                break;
            }
            T candidate = byId.get(oldest);
            if (candidate != null && isDone.test(candidate)) {
                byId.remove(oldest, candidate);
            } else if (candidate != null) {
                order.addLast(oldest);
                break;
            }
        }
    }

    T get(String id) {
        return byId.get(id);
    }

    void remove(String id) {
        byId.remove(id);
    }

    java.util.Collection<T> values() {
        return byId.values();
    }
}
