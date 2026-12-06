package com.knocker.util;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Equivalente a system.runTimeout / system.run del Script API de Bedrock. */
public final class Scheduler {
    private static final class Task {
        long runAt;
        Runnable r;
    }

    private static final List<Task> TASKS = new ArrayList<>();
    private static final List<Task> PENDING = new ArrayList<>();
    private static long now = 0;

    private Scheduler() {}

    public static long now() {
        return now;
    }

    public static void later(int ticks, Runnable r) {
        Task t = new Task();
        t.runAt = now + Math.max(0, ticks);
        t.r = r;
        PENDING.add(t);
    }

    public static void tick() {
        now++;
        if (!PENDING.isEmpty()) {
            TASKS.addAll(PENDING);
            PENDING.clear();
        }
        Iterator<Task> it = TASKS.iterator();
        List<Runnable> due = new ArrayList<>();
        while (it.hasNext()) {
            Task t = it.next();
            if (t.runAt <= now) {
                due.add(t.r);
                it.remove();
            }
        }
        for (Runnable r : due) {
            try {
                r.run();
            } catch (Throwable ex) {
                ex.printStackTrace();
            }
        }
    }

    public static void clear() {
        TASKS.clear();
        PENDING.clear();
    }
}
