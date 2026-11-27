package dev.elytraflight;

public final class TeleportClock {
    public static final int TELEPORT_GROUND_TICKS = 5;
    public static final int CLICK_QUIET_TICKS = 30;
    private volatile int sinceTeleport = Integer.MAX_VALUE / 2;

    public void tick() {
        sinceTeleport = sinceTeleport + 1;
    }

    public void teleported() {
        sinceTeleport = 0;
    }

    public boolean groundFromTeleport() {
        return sinceTeleport < TELEPORT_GROUND_TICKS;
    }

    public boolean clicksQuiet() {
        return sinceTeleport < CLICK_QUIET_TICKS;
    }
}
