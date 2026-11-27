package dev.elytraflight;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

public final class ClearHold {
    private static final int NO_PING = Integer.MIN_VALUE;
    private boolean engaged;
    private boolean holdActive;
    private boolean exposed;
    private int lastPingId = NO_PING;
    private int holdPingId = NO_PING;
    private final ArrayDeque<Integer> tentative = new ArrayDeque<>();
    private final ArrayDeque<Integer> held = new ArrayDeque<>();

    public void engage() {
        engaged = true;
        exposed = false;
        holdActive = false;
        holdPingId = NO_PING;
        tentative.clear();
        held.clear();
    }

    public List<Integer> disengage() {
        var out = drainAll();
        engaged = false;
        holdActive = false;
        exposed = false;
        holdPingId = NO_PING;
        lastPingId = NO_PING;
        return out;
    }

    public boolean engaged() {
        return engaged;
    }

    public boolean active() {
        return holdActive;
    }

    public boolean exposed() {
        return exposed;
    }

    public int holdPingId() {
        return holdPingId;
    }

    public List<Integer> pending() {
        return List.copyOf(held);
    }

    public List<Integer> tentativePending() {
        return List.copyOf(tentative);
    }

    public void heardPing(int id) {
        lastPingId = id;
    }

    public void glideCleared() {
        if (!engaged || exposed) return;
        if (!holdActive) holdPingId = lastPingId;
        holdActive = true;
        while (!tentative.isEmpty()) held.addLast(tentative.pollFirst());
    }

    public boolean tryHold(int id) {
        if (!engaged || exposed) return false;
        if (!holdActive) {
            tentative.addLast(id);
            return true;
        }
        held.addLast(id);
        return true;
    }

    public List<Integer> releaseTentative() {
        if (holdActive) return List.of();
        var out = new ArrayList<Integer>(tentative.size());
        while (!tentative.isEmpty()) out.add(tentative.pollFirst());
        return out;
    }

    public List<Integer> flush() {
        var out = new ArrayList<Integer>(held.size());
        while (!held.isEmpty()) out.add(held.pollFirst());
        return out;
    }

    public void flushInto(IntConsumer send) {
        for (int id : flush()) send.accept(id);
    }

    public List<Integer> burstFlush() {
        var out = drainAll();
        holdActive = false;
        exposed = false;
        holdPingId = NO_PING;
        return out;
    }

    public void burstFlushInto(IntConsumer send) {
        for (int id : burstFlush()) send.accept(id);
    }

    public List<Integer> onTeleport() {
        var out = drainAll();
        if (holdActive) {
            holdActive = false;
            exposed = true;
            holdPingId = NO_PING;
        }
        return out;
    }

    private List<Integer> drainAll() {
        var out = new ArrayList<Integer>(tentative.size() + held.size());
        while (!tentative.isEmpty()) out.add(tentative.pollFirst());
        while (!held.isEmpty()) out.add(held.pollFirst());
        return out;
    }
}
