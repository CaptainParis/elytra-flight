package dev.elytraflight;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClearHoldTest {
    @Test
    void aClearWhileEngagedStartsTheHoldOnTheLastPing() {
        var hold = new ClearHold();
        hold.engage();
        hold.heardPing(41);
        assertFalse(hold.active());
        hold.glideCleared();
        assertTrue(hold.active());
        assertEquals(41, hold.holdPingId());
    }

    @Test
    void aClearWithNoEngageDoesNothing() {
        var hold = new ClearHold();
        hold.heardPing(7);
        hold.glideCleared();
        assertFalse(hold.active());
        assertFalse(hold.tryHold(7));
    }

    @Test
    void beforeAClearPingsParkTentatively() {
        var hold = new ClearHold();
        hold.engage();
        assertTrue(hold.tryHold(1));
        assertTrue(hold.tryHold(2));
        assertEquals(List.of(1, 2), hold.tentativePending());
        assertTrue(hold.pending().isEmpty());
    }

    @Test
    void aTickWithNoClearReleasesTentativePongs() {
        var hold = new ClearHold();
        hold.engage();
        hold.tryHold(3);
        hold.tryHold(4);
        assertEquals(List.of(3, 4), hold.releaseTentative());
        assertTrue(hold.tentativePending().isEmpty());
        assertFalse(hold.active());
    }

    @Test
    void aClearPromotesTentativeAndHoldsLaterPings() {
        var hold = new ClearHold();
        hold.engage();
        hold.heardPing(10);
        hold.tryHold(10);
        hold.heardPing(11);
        hold.tryHold(11);
        hold.glideCleared();
        assertTrue(hold.active());
        assertTrue(hold.tryHold(12));
        assertEquals(List.of(10, 11, 12), hold.pending());
        assertTrue(hold.tentativePending().isEmpty());
    }

    @Test
    void sameTickPingThenFlagsKeepsTheCompanionPongs() {
        var hold = new ClearHold();
        hold.engage();
        hold.heardPing(-643);
        assertTrue(hold.tryHold(-643));
        hold.heardPing(-644);
        assertTrue(hold.tryHold(-644));
        hold.glideCleared();
        assertEquals(List.of(-643, -644), hold.pending());
        assertTrue(hold.tryHold(-645));
        assertEquals(List.of(-643, -644, -645), hold.pending());
        assertTrue(hold.releaseTentative().isEmpty(), "active hold keeps tentative drain closed");
    }

    @Test
    void flushDrainsInOrderAndEndsNothingElse() {
        var hold = engagedClear(1);
        hold.tryHold(1);
        hold.tryHold(2);
        assertEquals(List.of(1, 2), hold.flush());
        assertTrue(hold.pending().isEmpty());
        assertTrue(hold.active(), "flush keeps the hold for the next clear cycle");
    }

    @Test
    void aTeleportFlushesAndExposesSoTheNextPingIsNotHeld() {
        var hold = engagedClear(5);
        hold.tryHold(5);
        assertEquals(List.of(5), hold.onTeleport());
        assertFalse(hold.active());
        assertTrue(hold.exposed());
        assertFalse(hold.tryHold(6));
    }

    @Test
    void disengageFlushesAndClears() {
        var hold = engagedClear(3);
        hold.tryHold(3);
        assertEquals(List.of(3), hold.disengage());
        assertFalse(hold.active());
        assertFalse(hold.engaged());
        assertTrue(hold.pending().isEmpty());
    }

    @Test
    void burstFlushesBeforeTheStartAndDropsTheHold() {
        var hold = engagedClear(8);
        hold.tryHold(8);
        hold.tryHold(9);
        var sent = new ArrayList<Integer>();
        hold.burstFlushInto(sent::add);
        assertEquals(List.of(8, 9), sent);
        assertFalse(hold.active());
        assertFalse(hold.exposed());
    }

    private static ClearHold engagedClear(int latch) {
        var hold = new ClearHold();
        hold.engage();
        hold.heardPing(latch);
        hold.glideCleared();
        return hold;
    }
}
