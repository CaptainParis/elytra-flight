package dev.elytraflight;

public final class ClickRule {
    public static final int RESYNC_AFTER = 40;

    public enum Verdict { REFUSE, CLICK, RESYNC_THEN_CLICK }

    private long lastClick = Long.MIN_VALUE / 2;

    public Verdict before(long tick, boolean inputHeld, boolean teleporting) {
        return teleporting ? Verdict.REFUSE : before(tick, inputHeld);
    }

    public Verdict before(long tick, boolean inputHeld) {
        if (inputHeld) return Verdict.REFUSE;
        boolean resync = tick - lastClick > RESYNC_AFTER || tick < lastClick;
        lastClick = tick;
        return resync ? Verdict.RESYNC_THEN_CLICK : Verdict.CLICK;
    }
}
