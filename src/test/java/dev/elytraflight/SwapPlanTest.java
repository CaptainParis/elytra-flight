package dev.elytraflight;

import dev.elytraflight.SwapPlan.Action;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwapPlanTest {
    private static final int ANSWER_TICKS = 3;

    private static int run(SwapPlan plan, int ticks, boolean want) {
        boolean elytra = true;
        int on = 0, longest = 0;
        for (int t = 0; t < ticks; t++) {
            var a = plan.tick(want, elytra, false);
            if (a == Action.CHESTPLATE_ON) elytra = false;
            if (a == Action.ELYTRA_ON_WITH_JUMP_AND_START) {
                elytra = false;
            }
            if (a == Action.RELEASE) elytra = true;
            on = elytra ? on + 1 : 0;
            longest = Math.max(longest, on);
        }
        return longest;
    }

    @Test
    void theServerNeverSeesTheTwentyTicksThatWear() {
        var plan = new SwapPlan(10);
        plan.tick(true, true, false);
        plan.tick(true, true, false);
        plan.tick(true, true, false);
        plan.tick(true, true, false);
        assertTrue(plan.swapping());
        assertTrue(run(plan, 2000, true) < 20);
    }

    @Test
    void itStartsOnlyWithTheElytraOn() {
        var plan = new SwapPlan(10);
        for (int t = 0; t < 20; t++) assertEquals(Action.NONE, plan.tick(true, false, false));
        assertFalse(plan.swapping());
    }

    @Test
    void aBurstOpensEarlyForARocket() {
        var plan = new SwapPlan(10);
        assertEquals(Action.CHESTPLATE_ON, plan.tick(true, true, false));
        assertTrue(plan.swapping());
        assertEquals(Action.NONE, plan.tick(true, false, true), "burst gap after engage");
        assertEquals(Action.NONE, plan.tick(true, false, false), "not due yet");
        assertEquals(Action.ELYTRA_ON_WITH_JUMP_AND_START, plan.tick(true, false, true));
    }

    @Test
    void stoppingPutsTheElytraBackForReal() {
        var plan = new SwapPlan(10);
        for (int t = 0; t < 5; t++) plan.tick(true, true, false);
        assertEquals(Action.RELEASE, plan.tick(false, false, false));
        assertFalse(plan.swapping());
    }

    private static final class Server implements SwapPlan.Wire {
        final ClickRule rule = new ClickRule();
        final List<String> sent = new ArrayList<>();
        final List<String> log = new ArrayList<>();
        final List<Integer> startTicks = new ArrayList<>();
        int tick;
        int starts;
        int refused;
        boolean jump;
        boolean unusedPress;
        boolean elytra = true;
        boolean clicksFail;
        boolean ground;
        boolean refusing;
        int glidingFrom = -1;

        private void say(String what) {
            sent.add(what);
            log.add(tick + " " + what);
        }

        @Override
        public boolean groundFlag() {
            return ground;
        }

        @Override
        public boolean serverGliding() {
            return glidingFrom >= 0 && tick >= glidingFrom;
        }

        @Override
        public boolean click(boolean toElytra) {
            if (clicksFail) return false;
            assertNotEquals(ClickRule.Verdict.REFUSE, rule.before(tick, jump), "a click with jump held, tick " + tick);
            elytra = toElytra;
            if (!toElytra) glidingFrom = -1;
            say(toElytra ? "click elytra" : "click chestplate");
            return true;
        }

        @Override
        public boolean clickBack() {
            return click(true);
        }

        @Override
        public void jump(boolean held) {
            if (held) assertFalse(jump, "a press that was never released, tick " + tick);
            jump = held;
            unusedPress = held;
            say(held ? "jump" : "release");
        }

        @Override
        public void flushClears() {
            say("flush");
        }

        @Override
        public void start() {
            assertTrue(elytra, "START with no elytra on, tick " + tick);
            assertTrue(jump && unusedPress, "START with no fresh jump, tick " + tick);
            unusedPress = false;
            starts++;
            startTicks.add(tick);
            say("START");
            if (ground || refusing) refused++;
            else glidingFrom = tick + ANSWER_TICKS;
        }
    }

    private static Action step(SwapPlan plan, Server server, boolean want, boolean rocket) {
        server.tick++;
        return plan.step(server, want, server.elytra, rocket);
    }

    private static SwapPlan swapping(Server server) {
        var plan = new SwapPlan(10);
        step(plan, server, true, false);
        assertTrue(plan.swapping());
        assertFalse(server.elytra);
        server.sent.clear();
        return plan;
    }

    @Test
    void everyStartFollowsAFreshJumpAndNoClickMeetsAHeldJump() {
        var server = new Server();
        var plan = new SwapPlan(10);
        for (int t = 0; t < 5000; t++) step(plan, server, t < 4990, t % 97 == 0);
        assertTrue(server.starts > 300, "only " + server.starts + " starts");
        assertFalse(server.jump, "the server was left with jump held");
        assertTrue(server.elytra, "a stopped swap leaves the elytra on");
    }

    @Test
    void theBurstGoesOutElytraStartAndChestplateInOneTick() {
        var server = new Server();
        var plan = swapping(server);
        for (int t = 0; t < 10; t++) step(plan, server, true, false);
        assertEquals(List.of("flush", "click elytra", "jump", "START", "release", "click chestplate"), server.sent);
        assertFalse(server.elytra, "chestplate is back on the burst tick");
        assertFalse(server.jump);
    }

    @Test
    void aBurstNeedsTwoTicksBeforeTheNext() {
        var server = new Server();
        var plan = swapping(server);
        for (int t = 0; t < 10; t++) step(plan, server, true, false);
        assertTrue(server.starts >= 1);
        int after = server.starts;
        step(plan, server, true, true);
        assertEquals(after, server.starts, "min gap 2, even for a rocket");
        step(plan, server, true, true);
        assertEquals(after + 1, server.starts);
    }

    @Test
    void aReleaseIsAStartLikeAnyOther() {
        var server = new Server();
        var plan = swapping(server);
        step(plan, server, false, false);
        assertEquals(List.of("click elytra", "jump", "START"), server.sent);
        server.sent.clear();
        step(plan, server, false, false);
        assertEquals(List.of("release"), server.sent);
    }

    @Test
    void anOutsideReleasePutsTheElytraOnWithAFreshJump() {
        var server = new Server();
        var plan = swapping(server);
        server.tick++;
        plan.release(server, server.elytra);
        assertEquals(List.of("click elytra", "jump", "START"), server.sent);
        assertFalse(plan.swapping());
        server.sent.clear();
        step(plan, server, false, false);
        assertEquals(List.of("release"), server.sent);
    }

    @Test
    void anOutsideReleaseAfterABurstPutsTheElytraBackOnce() {
        var server = new Server();
        var plan = swapping(server);
        for (int t = 0; t < 10; t++) step(plan, server, true, false);
        assertFalse(server.elytra, "same-tick swap-out left the chestplate on");
        server.sent.clear();
        server.tick++;
        plan.release(server, server.elytra);
        assertEquals(List.of("click elytra", "jump", "START"), server.sent);
        assertTrue(server.elytra);
    }

    @Test
    void aReleaseWithNoSwapRunningDoesNothing() {
        var server = new Server();
        new SwapPlan(10).release(server, true);
        assertEquals(List.of(), server.sent);
    }

    @Test
    void theJumpCanBeLetGoAtOnce() {
        var server = new Server();
        var plan = swapping(server);
        server.tick++;
        plan.release(server, server.elytra);
        plan.releaseJump(server);
        assertFalse(server.jump);
        server.sent.clear();
        plan.releaseJump(server);
        assertEquals(List.of(), server.sent);
    }

    @Test
    void aClickThatCantGoOutSendsNoJumpAndNoStart() {
        var server = new Server();
        var plan = swapping(server);
        server.clicksFail = true;
        for (int t = 0; t < 30; t++) step(plan, server, true, false);
        assertTrue(server.sent.stream().allMatch("flush"::equals), server.sent.toString());
        assertEquals(0, server.starts);
        assertFalse(server.jump);
    }

    @Test
    void aFailedBurstDoesNotClickAtItsEnd() {
        var server = new Server();
        var plan = swapping(server);
        server.clicksFail = true;
        for (int t = 0; t < 10; t++) step(plan, server, true, false);
        server.clicksFail = false;
        server.sent.clear();
        step(plan, server, true, false);

        assertTrue(server.sent.isEmpty() || server.sent.equals(List.of("flush")), server.sent.toString());
        assertFalse(server.elytra);
    }

    @Test
    void stopEndsTheSwapSilently() {
        var server = new Server();
        var plan = swapping(server);
        plan.stop();
        assertFalse(plan.swapping());
        step(plan, server, false, false);
        assertEquals(List.of(), server.sent);
    }

    @Test
    void aRocketGoesInTheWindowAfterABurst() {
        var server = new Server();
        var plan = new SwapPlan(10);
        step(plan, server, false, false);
        assertTrue(plan.rocketMayGo(), "the elytra is really worn");
        step(plan, server, true, false);
        assertFalse(plan.rocketMayGo(), "the chestplate is on, no burst yet");
        for (int t = 0; t < 10; t++) step(plan, server, true, false);
        assertFalse(plan.rocketMayGo(), "the burst's clicks landed this tick");
        step(plan, server, true, false);
        assertTrue(plan.rocketMayGo(), "server still has the glide from the START");
    }

    @Test
    void aNewEveryAppliesToTheNextBurstOfARunningSwap() {
        var server = new Server();
        var plan = swapping(server);
        plan.everyTicks(4);
        assertEquals(4, plan.everyTicks());
        for (int t = 0; t < 10; t++) step(plan, server, true, false);
        server.sent.clear();
        for (int t = 0; t < 5; t++) step(plan, server, true, false);
        assertTrue(server.sent.contains("START"));
        assertTrue(plan.swapping());
    }

    @Test
    void theModuleSendsItsOneStartThroughThePlan() throws IOException {
        var source = Files.readString(Path.of("src/main/java/dev/elytraflight/ChestSwapModule.java"));
        assertEquals(source.indexOf("START_ELYTRA_FLYING"), source.lastIndexOf("START_ELYTRA_FLYING"), "a second way to send START");
        int wire = source.indexOf("implements SwapPlan.Wire");
        assertTrue(wire >= 0 && wire < source.indexOf("START_ELYTRA_FLYING"), "START is sent outside the wire");
        assertTrue(source.contains("new ServerboundPlayerInputPacket(false, false, false, false, held, false, false)"), "the jump packet");
    }

    private static final class Clicks implements SwapPlan.Wire {
        int clicks, backs, starts;
        boolean backFails;
        @Override public boolean click(boolean toElytra) { clicks++; return true; }
        @Override public boolean clickBack() {
            if (backFails) return false;
            backs++;
            return true;
        }
        @Override public void jump(boolean held) { }
        @Override public void start() { starts++; }
    }

    private static SwapPlan swapping(Clicks wire) {
        var plan = new SwapPlan(10);
        for (int t = 0; t < 5; t++) plan.step(wire, true, true, false, false);
        assertTrue(plan.swapping());
        wire.clicks = 0;
        return plan;
    }

    @Test
    void noSwapStartsInATeleportBurst() {
        var wire = new Clicks();
        var plan = new SwapPlan(10);
        for (int t = 0; t < 100; t++) assertEquals(Action.NONE, plan.step(wire, true, true, t % 3 == 0, true));
        assertEquals(0, wire.clicks + wire.backs);
        assertFalse(plan.swapping());
    }

    @Test
    void aTeleportInASwapEndsItWithTheElytraOn() {
        var wire = new Clicks();
        var plan = swapping(wire);
        assertEquals(Action.RELEASE, plan.step(wire, true, false, false, true));
        assertEquals(1, wire.backs);
        assertEquals(1, wire.starts, "the elytra goes on with its START");
        assertFalse(plan.swapping());
    }

    @Test
    void aTeleportOnTheChestplateEndsTheSwapWithTheElytraOn() {
        var wire = new Clicks();
        var plan = swapping(wire);
        for (int t = 0; t < 12; t++) plan.step(wire, true, false, false, false);
        wire.clicks = 0;
        wire.backs = 0;
        wire.starts = 0;
        assertEquals(Action.RELEASE, plan.step(wire, true, false, false, true));
        assertEquals(1, wire.backs);
        assertEquals(1, wire.starts);
        assertFalse(plan.swapping());
    }

    @Test
    void aReleaseInATeleportBurstGoesOutAtOnce() {
        var wire = new Clicks();
        var plan = swapping(wire);
        plan.release(wire, false);
        assertEquals(1, wire.backs);
        assertEquals(1, wire.starts);
        assertFalse(plan.swapping());
    }

    @Test
    void aReleaseWhoseClickCantGoOutIsTriedEveryTickUntilItDoes() {
        var wire = new Clicks();
        var plan = swapping(wire);
        wire.backFails = true;
        plan.release(wire, false);
        assertEquals(0, wire.starts, "no START with the elytra still off");
        assertFalse(plan.swapping(), "Zenith's flag must not stay held over a click that hasn't gone out");
        assertTrue(plan.releaseOwed());
        assertEquals(Action.RELEASE, plan.step(wire, false, false, false, true));
        assertTrue(plan.releaseOwed());
        wire.backFails = false;
        assertEquals(Action.RELEASE, plan.step(wire, false, false, false, true));
        assertEquals(1, wire.backs);
        assertEquals(1, wire.starts);
        assertFalse(plan.releaseOwed());
        assertEquals(Action.NONE, plan.step(wire, false, false, false, true));
        assertEquals(1, wire.backs, "and it goes out once");
    }

    @Test
    void aCallerThatLetsGoIsReleasedLikeAnyOther() {
        var wire = new Clicks();
        var plan = swapping(wire);
        wire.backFails = true;
        assertEquals(Action.RELEASE, plan.step(wire, false, false, false, false));
        assertTrue(plan.releaseOwed());
        assertEquals(0, wire.clicks, "the click that may be refused is not the one a release uses");
    }

    @Test
    void aReleaseThatFindsTheElytraOnOwesNothing() {
        var wire = new Clicks();
        var plan = swapping(wire);
        wire.backFails = true;
        plan.release(wire, true);
        assertFalse(plan.releaseOwed());
        assertEquals(0, wire.starts);
    }

    @Test
    void aPlayerThatIsDownOwesNothing() {
        var wire = new Clicks();
        var plan = swapping(wire);
        wire.backFails = true;
        plan.release(wire, false);
        plan.stop();
        assertFalse(plan.releaseOwed());
        wire.backFails = false;
        assertEquals(Action.NONE, plan.step(wire, false, false, false, false));
        assertEquals(0, wire.backs);
    }

    @Test
    void aCallerThatLetsGoOnTheChestplatePutsTheElytraBack() {
        var server = new Server();
        var plan = swapping(server);
        for (int t = 0; t < 10; t++) step(plan, server, true, false);
        assertFalse(server.elytra);
        server.sent.clear();
        assertEquals(Action.RELEASE, step(plan, server, false, false));
        assertEquals(List.of("click elytra", "jump", "START"), server.sent);
        assertTrue(server.elytra);
        assertFalse(plan.swapping());
    }

    @Test
    void aTeleportBurstCountsAsTime() {
        var wire = new Clicks();
        var plan = swapping(wire);
        plan.step(wire, true, false, false, true);
        assertFalse(plan.rocketMayGo(), "the click went out this tick");
        plan.step(wire, false, true, false, true);
        assertTrue(plan.rocketMayGo());
    }

    @Test
    void theFirstBurstBeatsTheFirstRejectedMove() {
        var server = new Server();
        var plan = new SwapPlan(5);
        step(plan, server, true, false);
        int waited = 0;
        while (!server.sent.contains("START") && waited < 30) {
            waited++;
            step(plan, server, true, false);
        }
        assertTrue(waited < SwapPlan.FIRST_REJECTED_MOVE_TICKS, "burst " + waited + " ticks after the click");
    }

    @Test
    void recordedFlightTheElytraIsBackTheTickAfterTheFirstTeleport() {
        var mode = new TeleportClock();
        var server = new Server();
        var plan = new SwapPlan(5);
        step(plan, server, true, false);
        assertFalse(server.elytra);
        server.sent.clear();
        int backAt = -1;
        for (int t = 49327; t <= 49410; t++) {
            mode.tick();
            server.tick++;
            if (t == 49337) plan.release(server, server.elytra);
            plan.step(server, true, server.elytra, false, mode.clicksQuiet());
            if (backAt < 0 && server.sent.contains("START") && mode.clicksQuiet()) backAt = t;
            if (t >= 49333 && (t - 49333) % 2 == 0) mode.teleported();
        }
        assertEquals(49334, backAt);
        assertTrue(server.elytra, "the release found the chestplate on");
        assertEquals(1, server.sent.stream().filter("click elytra"::equals).count() - server.sent.stream().filter("click chestplate"::equals).count());
        assertFalse(plan.swapping());
    }

    private static void replay(Server server, SwapPlan plan, TeleportClock mode, int to, IntPredicate teleportAfter) {
        for (int t = 859; t <= to; t++) {
            server.tick = t;
            server.ground = teleportAfter.test(t - 1);
            plan.releaseJump(server);
            plan.step(server, true, server.elytra, false, mode.clicksQuiet());
            mode.tick();
            if (teleportAfter.test(t)) mode.teleported();
        }
    }

    private static List<String> from(Server server, int tick) {
        return server.log.stream().filter(l -> Integer.parseInt(l.substring(0, l.indexOf(' '))) >= tick).toList();
    }

    @Test
    void theStartWaitsForTheFirstTickOffTheGround() {
        var server = new Server();
        var plan = new SwapPlan(5);
        replay(server, plan, new TeleportClock(), 880, t -> t == 869);
        assertEquals(0, server.refused, server.log.toString());
        assertEquals(List.of(864, 869, 871), server.startTicks);
        assertEquals(List.of("870 click elytra", "871 jump", "871 START", "872 release"), from(server, 870));
        assertTrue(server.elytra);
        assertFalse(plan.swapping());
        assertFalse(plan.restartOwed());
    }

    @Test
    void aStartThatDoesntTakeIsTriedOnceMoreWithANewPressThenGivenUp() {
        var server = new Server();
        server.refusing = true;
        var plan = new SwapPlan(5);
        replay(server, plan, new TeleportClock(), 871, t -> t == 869);
        assertTrue(plan.restartOwed());
        replayTail(server, plan, 872, 900);
        assertEquals(List.of(864, 869, 871, 871 + SwapPlan.RESTART_GAP_TICKS), server.startTicks);
        assertEquals(SwapPlan.RESTART_TRIES, server.startTicks.size() - 2);
        assertFalse(plan.restartOwed());
        assertFalse(server.jump);
    }

    private static void replayTail(Server server, SwapPlan plan, int from, int to) {
        for (int t = from; t <= to; t++) {
            server.tick = t;
            server.ground = false;
            plan.releaseJump(server);
            plan.step(server, true, server.elytra, false, true);
        }
    }

    @Test
    void teleportsEveryOtherTickLeaveATickToStartOn() {
        var server = new Server();
        var plan = new SwapPlan(5);
        replay(server, plan, new TeleportClock(), 900, t -> t >= 869 && (t - 869) % 2 == 0);
        assertEquals(0, server.refused, server.log.toString());
        assertEquals(List.of(864, 869, 871), server.startTicks);
    }

    @Test
    void aRetryThatMeetsATeleportsGroundWaitsForTheNextTickOff() {
        var server = new Server();
        server.refusing = true;
        var plan = new SwapPlan(5);
        replay(server, plan, new TeleportClock(), 900, t -> t == 869 || t == 871 + SwapPlan.RESTART_GAP_TICKS - 1);
        assertEquals(List.of(864, 869, 871, 871 + SwapPlan.RESTART_GAP_TICKS + 1), server.startTicks);
    }

    @Test
    void noTickOffTheGroundMeansNoStartAndTheWaitEnds() {
        var server = new Server();
        var plan = new SwapPlan(5);
        replay(server, plan, new TeleportClock(), 900, t -> t >= 869);

        assertEquals(List.of(864, 869), server.startTicks);
        assertTrue(server.elytra, "the click isn't what waits");
        assertFalse(plan.restartOwed());
        assertFalse(server.jump);
    }

    @Test
    void anOwedStartWaitsWhileTheServerStillGlides() {
        var server = new Server();
        var plan = swapping(server);
        server.glidingFrom = 0;
        server.ground = true;
        server.tick++;
        plan.step(server, true, false, false, true);
        assertEquals(List.of("click elytra"), server.sent);
        server.ground = false;
        server.glidingFrom = 0;
        for (int t = 0; t < 2; t++) {
            server.tick++;
            plan.step(server, true, true, false, true);
        }
        assertEquals(List.of("click elytra"), server.sent);
        server.glidingFrom = -1;
        server.tick++;
        plan.step(server, true, true, false, true);
        assertEquals(List.of("click elytra", "jump", "START"), server.sent);
    }

    @Test
    void anOutsideReleaseOnATeleportsGroundTickWaitsToo() {
        var server = new Server();
        var plan = swapping(server);
        server.ground = true;
        server.tick++;
        plan.release(server, server.elytra);
        assertEquals(List.of("click elytra"), server.sent);
        assertTrue(plan.restartOwed());
        server.ground = false;
        server.tick++;
        plan.step(server, false, server.elytra, false, true);
        assertEquals(List.of("click elytra", "jump", "START"), server.sent);
        assertEquals(0, server.refused);
    }

    @Test
    void aReleaseOwedFromTheGroundTickStartsOffIt() {
        var server = new Server();
        var plan = swapping(server);
        server.clicksFail = true;
        server.ground = true;
        server.tick++;
        plan.step(server, true, false, false, true);
        assertTrue(plan.releaseOwed());
        server.clicksFail = false;
        server.ground = false;
        server.tick++;
        plan.step(server, true, false, false, true);
        assertEquals(List.of("click elytra", "jump", "START"), server.sent);
        assertEquals(0, server.refused);
    }

    @Test
    void aPlayerReallyDownOwesNoStart() {
        var server = new Server();
        var plan = swapping(server);
        server.ground = true;
        server.tick++;
        plan.step(server, true, false, false, true);
        assertTrue(plan.restartOwed());
        plan.stop();
        assertFalse(plan.restartOwed());
        server.sent.clear();
        server.tick++;
        plan.step(server, false, server.elytra, false, true);
        assertEquals(List.of(), server.sent);
    }

    @Test
    void aHandoverSendsTheStartThatWasWaiting() {
        var server = new Server();
        var plan = swapping(server);
        server.ground = true;
        server.tick++;
        plan.release(server, server.elytra);
        plan.restartNow(server);
        plan.releaseJump(server);
        assertEquals(List.of("click elytra", "jump", "START", "release"), server.sent);
        assertFalse(plan.restartOwed());
    }

    @Test
    void aHandoverAfterTheStartWentOutSendsNoSecond() {
        var server = new Server();
        var plan = swapping(server);
        server.tick++;
        plan.step(server, true, false, false, true);
        assertEquals(List.of("click elytra", "jump", "START"), server.sent);
        plan.restartNow(server);
        assertEquals(1, server.starts);
    }
}
