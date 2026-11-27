package dev.elytraflight;

public final class SwapPlan {
    public static final int MAX_HOLD_TICKS = 6;
    public static final int BURST_GAP_TICKS = 2;
    public static final int SETTLE_TICKS = 4;
    public static final int FIRST_REJECTED_MOVE_TICKS = 7;
    public static final int RECOVERY_TICKS = 20;
    public static final int RESTART_GAP_TICKS = 4;
    public static final int RESTART_TRIES = 2;
    public static final int RESTART_TICKS = 8;

    public enum Action { NONE, CHESTPLATE_ON, ELYTRA_ON_WITH_JUMP_AND_START, RELEASE }

    public interface Wire {
        boolean click(boolean toElytra);

        boolean clickBack();

        void jump(boolean held);

        void start();

        default void flushClears() {}

        default boolean groundFlag() {
            return false;
        }

        default boolean serverGliding() {
            return false;
        }
    }

    private int everyTicks;
    private int tick;
    private int lastClick = -100;
    private boolean swapping;
    private int lastBurst = -100;
    private int next;
    private boolean jumpHeld;
    private boolean releaseOwed;
    private boolean afterTeleport;
    private boolean restartOwed;
    private int restartTries;
    private int restartUntil;
    private int lastStart = -100;

    public SwapPlan(int everyTicks) {
        this.everyTicks = everyTicks;
    }

    public boolean swapping() {
        return swapping;
    }

    public int everyTicks() {
        return everyTicks;
    }

    public void everyTicks(int ticks) {
        everyTicks = ticks;
    }

    public boolean rocketMayGo() {
        return tick > lastClick && (!swapping || tick - lastBurst <= MAX_HOLD_TICKS);
    }

    public Action tick(boolean want, boolean elytraOn, boolean rocketWaiting) {
        tick++;
        if (!want) {
            if (!swapping) return Action.NONE;
            swapping = false;
            return click(Action.RELEASE);
        }
        if (!swapping) {
            if (!elytraOn || tick - lastClick < SETTLE_TICKS) return Action.NONE;
            swapping = true;
            next = tick + everyTicks;
            lastBurst = tick;
            return click(Action.CHESTPLATE_ON);
        }
        if (elytraOn) return tick - lastClick >= SETTLE_TICKS ? click(Action.CHESTPLATE_ON) : Action.NONE;
        if (tick - lastBurst < BURST_GAP_TICKS) return Action.NONE;
        if (!rocketWaiting && tick < next) return Action.NONE;
        lastBurst = tick;
        return click(Action.ELYTRA_ON_WITH_JUMP_AND_START);
    }

    private Action click(Action a) {
        lastClick = tick;
        return a;
    }

    public Action step(Wire wire, boolean want, boolean elytraOn, boolean rocketWaiting) {
        releaseJump(wire);
        var action = tick(want, elytraOn, rocketWaiting);
        switch (action) {
            case CHESTPLATE_ON -> {
                if (elytraOn) wire.click(false);
            }
            case ELYTRA_ON_WITH_JUMP_AND_START -> {
                if (!elytraOn) {
                    wire.flushClears();
                    if (startGlide(wire, false)) {
                        releaseJump(wire);
                        if (wire.click(false)) {
                            lastClick = tick;
                            next = tick + everyTicks;
                        }
                    }
                }
            }
            case RELEASE -> releaseOwed = !elytraOn && !startGlide(wire, true);
            case NONE -> { }
        }
        return action;
    }

    private boolean startGlide(Wire wire, boolean back) {
        if (!(back ? wire.clickBack() : wire.click(true))) return false;
        if (back && (afterTeleport || wire.groundFlag())) {
            restartOwed = true;
            restartTries = 0;
            restartUntil = tick + RESTART_TICKS;
            lastStart = -100;
            restart(wire);
        } else {
            press(wire);
        }
        return true;
    }

    private void press(Wire wire) {
        wire.jump(true);
        jumpHeld = true;
        wire.start();
    }

    private void restart(Wire wire) {
        releaseJump(wire);
        if (tick - lastStart < RESTART_GAP_TICKS) return;
        if (restartTries >= RESTART_TRIES || tick > restartUntil) {
            restartOwed = false;
            return;
        }
        if (wire.groundFlag() || wire.serverGliding()) return;
        restartTries++;
        lastStart = tick;
        press(wire);
    }

    public boolean restartOwed() {
        return restartOwed;
    }

    public void restartNow(Wire wire) {
        boolean unsent = restartOwed && restartTries == 0 && !wire.serverGliding();
        restartOwed = false;
        if (unsent) press(wire);
    }

    public void releaseJump(Wire wire) {
        if (!jumpHeld) return;
        jumpHeld = false;
        wire.jump(false);
    }

    public boolean releaseOwed() {
        return releaseOwed;
    }

    public void release(Wire wire, boolean elytraOn) {
        releaseJump(wire);
        if (!swapping && !releaseOwed) return;
        stop();
        releaseOwed = !elytraOn && !startGlide(wire, true);
    }

    public Action step(Wire wire, boolean want, boolean elytraOn, boolean rocketWaiting, boolean quiet) {
        afterTeleport = quiet;
        if (releaseOwed || quiet && swapping) {
            tick++;
            release(wire, elytraOn);
            return Action.RELEASE;
        }
        if (restartOwed) {
            tick++;
            restart(wire);
            return Action.NONE;
        }
        if (quiet) {
            tick++;
            releaseJump(wire);
            return Action.NONE;
        }
        return step(wire, want, elytraOn, rocketWaiting);
    }

    public void stop() {
        releaseOwed = false;
        restartOwed = false;
        swapping = false;
        lastClick = tick;
    }
}
