package dev.elytraflight;

import com.github.rfresh2.EventConsumer;
import com.zenith.Proxy;
import com.zenith.cache.data.inventory.Container;
import com.zenith.event.client.ClientBotTick;
import com.zenith.feature.inventory.actions.MoveToHotbarSlot;
import com.zenith.feature.player.World;
import com.zenith.mc.item.ItemData;
import com.zenith.mc.item.ItemRegistry;
import com.zenith.module.api.Module;
import com.zenith.network.codec.PacketHandlerCodec;
import com.zenith.network.codec.PacketHandlerStateCodec;
import org.geysermc.mcprotocollib.protocol.data.ProtocolState;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.EntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.MetadataTypes;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ByteEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.PlayerState;
import org.geysermc.mcprotocollib.protocol.data.game.inventory.MoveToHotbarAction;
import org.geysermc.mcprotocollib.protocol.data.game.item.ItemStack;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundPingPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundPongPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.ClientboundSetEntityDataPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundPlayerPositionPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.level.ServerboundPlayerInputPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.player.ServerboundPlayerCommandPacket;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;

import static com.github.rfresh2.EventConsumer.of;
import static com.zenith.Globals.BARITONE;
import static com.zenith.Globals.BOT;
import static com.zenith.Globals.CACHE;

public final class ChestSwapModule extends Module {
    private static final int CHEST_SLOT = 6;
    private static final int HOTBAR = 36;
    private static final int ELYTRA_MIN_LEFT = 2;
    private static final int PAIR_SETTLE_TICKS = 5;
    private static final int MOVE_GAP_TICKS = 10;
    private static final int CLEARANCE_EVERY_TICKS = 5;
    private final ElytraFlightConfig config;
    private final Logger log;
    private final ClickRule clickRule = new ClickRule();
    private final ClearHold clearHold = new ClearHold();
    private final TeleportClock teleports = new TeleportClock();
    private final SwapPlan.Wire wire = new Packets();
    private SwapPlan plan;
    private volatile boolean forceGlide;
    private volatile boolean serverGliding;
    private volatile int glideHolds;
    private volatile int bursts;
    private volatile int pairSlot = -1;
    private volatile boolean paused;
    private volatile boolean rocketWaiting;
    private int ticks;
    private int glideTicks;
    private double clearance = Double.NaN;
    private int lastClick = -100;
    private int lastChestClick = -100;
    private boolean clickedElytra;
    private int recheckAt;
    private int releasedAt = -100;

    public ChestSwapModule(ElytraFlightConfig config, Logger log) {
        this.config = config;
        this.log = log;
        this.plan = new SwapPlan(Math.max(1, config.everyTicks));
    }

    @Override
    public boolean enabledSetting() {
        return config.enabled;
    }

    @Override
    public void onDisable() {
        release();
    }

    @Override
    public List<EventConsumer<?>> registerEvents() {
        return List.of(
            of(ClientBotTick.class, e -> tick()),
            of(ClientBotTick.Stopped.class, e -> handover())
        );
    }

    @Override
    public PacketHandlerCodec registerClientPacketHandlerCodec() {
        return PacketHandlerCodec.clientBuilder()
            .setId("elytra-flight-chest-swap")

            .setPriority(1000)
            .state(ProtocolState.GAME, PacketHandlerStateCodec.clientBuilder()
                .inbound(ClientboundSetEntityDataPacket.class, (packet, session) -> holdGlideFlag(packet))
                .inbound(ClientboundPingPacket.class, (packet, session) -> holdPing(packet))
                .inbound(ClientboundPlayerPositionPacket.class, (packet, session) -> {
                    teleports.teleported();
                    return packet;
                })
                .build())
            .build();
    }

    public void pause(boolean paused) {
        this.paused = paused;
    }

    public boolean paused() {
        return paused;
    }

    public void rocketWaiting(boolean waiting) {
        rocketWaiting = waiting;
    }

    public synchronized boolean rocketMayGo() {
        return plan.rocketMayGo() || plan.swapping() && (serverGliding || clearHold.active());
    }

    public boolean serverGliding() {
        return serverGliding;
    }

    public boolean swapping() {
        return forceGlide;
    }

    public synchronized boolean recovering() {
        return ticks - releasedAt < SwapPlan.RECOVERY_TICKS;
    }

    public synchronized int everyTicks() {
        return plan.everyTicks();
    }

    public synchronized void everyTicks(int ticks) {
        plan.everyTicks(Math.max(1, ticks));
    }

    public int pairSlot() {
        return pairSlot;
    }

    public int bursts() {
        return bursts;
    }

    public int glideHolds() {
        return glideHolds;
    }

    public synchronized double clearance() {
        return clearance;
    }

    public synchronized void release() {
        if (!plan.swapping()) return;
        if (!inAir()) {
            drop();
            return;
        }
        plan.release(wire, elytraWorn());
        ended();
    }

    private synchronized void tick() {
        ticks++;
        teleports.tick();
        try {
            plan.releaseJump(wire);

            if (clearHold.engaged() && !clearHold.active()) sendPongs(clearHold.releaseTentative());
            boolean quiet = teleports.clicksQuiet();
            if (quiet && clearHold.engaged()) sendPongs(clearHold.onTeleport());
            boolean air = inAir();
            if (!air && (plan.swapping() || plan.releaseOwed() || plan.restartOwed())) drop();
            glideTicks = air && (serverGliding || forceGlide) ? glideTicks + 1 : 0;
            if (ticks % CLEARANCE_EVERY_TICKS == 0) clearance = clearanceNow();
            boolean high = Double.isNaN(clearance) || clearance > config.minClearance;
            boolean want = air && !paused && high && glideTicks > config.glideTicksBeforeSwap && pairReady();
            boolean was = plan.swapping();
            var action = plan.step(wire, want, elytraWorn(), rocketWaiting, quiet);
            forceGlide = plan.swapping();
            if (!was && plan.swapping()) {
                clearHold.engage();
                log.info("elytra-flight: chest swap on at {} (pair in hotbar slot {})", where(), pairSlot + 1);
            }
            if (action == SwapPlan.Action.ELYTRA_ON_WITH_JUMP_AND_START) bursts++;
            if (action == SwapPlan.Action.RELEASE && was) ended();
            if (recheckAt != 0 && ticks >= recheckAt) {
                recheckAt = 0;

                if (!forceGlide && !serverGliding) setCachedGlide(false);
            }
        } catch (RuntimeException e) {
            log.error("elytra-flight: chest swap tick failed", e);
        }
    }

    private void ended() {
        forceGlide = false;
        sendPongs(clearHold.disengage());
        releasedAt = ticks;
        recheckAt = ticks + SwapPlan.SETTLE_TICKS;
        log.info("elytra-flight: chest swap off at {}", where());
    }

    private void drop() {
        plan.stop();
        forceGlide = false;
        sendPongs(clearHold.disengage());
        if (!serverGliding) setCachedGlide(false);
        log.info("elytra-flight: chest swap stopped at {}", where());
    }

    private synchronized void handover() {
        if (Proxy.getInstance().isConnected()) {
            release();

            plan.restartNow(wire);
            plan.releaseJump(wire);
            return;
        }
        if (forceGlide && !serverGliding) setCachedGlide(false);
        forceGlide = false;
        sendPongs(clearHold.disengage());

        serverGliding = false;
        recheckAt = 0;
        pairSlot = -1;
        glideTicks = 0;
        plan = new SwapPlan(plan.everyTicks());
    }

    private void sendPongs(List<Integer> ids) {
        for (int id : ids) sendClientPacket(new ServerboundPongPacket(id));
    }

    private ClientboundSetEntityDataPacket holdGlideFlag(ClientboundSetEntityDataPacket packet) {
        if (packet.getEntityId() != CACHE.getPlayerCache().getEntityId()) return packet;
        List<EntityMetadata<?, ?>> metadata = packet.getMetadata();
        for (int i = 0; i < metadata.size(); i++) {
            if (metadata.get(i).getId() != 0 || !(metadata.get(i) instanceof ByteEntityMetadata flags)) continue;
            byte value = flags.getPrimitiveValue();
            synchronized (this) {
                serverGliding = (value & 0x80) != 0;
                if (forceGlide && !serverGliding) clearHold.glideCleared();
                if (!forceGlide || serverGliding) return packet;
                glideHolds++;
            }
            var copy = new ArrayList<>(metadata);
            copy.set(i, new ByteEntityMetadata(0, MetadataTypes.BYTE, (byte) (value | 0x80)));
            return new ClientboundSetEntityDataPacket(packet.getEntityId(), copy);
        }
        return packet;
    }

    private ClientboundPingPacket holdPing(ClientboundPingPacket packet) {
        synchronized (this) {
            clearHold.heardPing(packet.getId());
            if (clearHold.tryHold(packet.getId())) return null;
        }
        return packet;
    }

    private void setCachedGlide(boolean on) {
        var meta = CACHE.getPlayerCache().getThePlayer().getMetadata().get(0);
        if (meta instanceof ByteEntityMetadata flags) {
            byte v = flags.getPrimitiveValue();
            flags.setValue((byte) (on ? v | 0x80 : v & ~0x80));
        }
    }

    private boolean inAir() {
        return (!BOT.isOnGround() || teleports.groundFromTeleport()) && !BOT.isTouchingWater() && !BOT.isTouchingLava();
    }

    private static double clearanceNow() {
        int bx = (int) Math.floor(BOT.getX()), bz = (int) Math.floor(BOT.getZ());
        if (!World.isChunkLoadedBlockPos(bx, bz)) return Double.NaN;
        int bottom = World.getCurrentDimension().minY();
        double y = BOT.getY();
        for (int by = (int) Math.floor(y) - 1; by >= bottom; by--) if (!World.getBlock(bx, by, bz).isAir()) return y - (by + 1);
        return y - bottom;
    }

    private boolean elytraWorn() {
        return settling() ? clickedElytra : isGlider(inventory(CHEST_SLOT));
    }

    private boolean settling() {
        return ticks - lastChestClick < SwapPlan.SETTLE_TICKS;
    }

    private boolean pairReady() {
        if (pairSlot >= 0 && ticks - lastClick < PAIR_SETTLE_TICKS) return true;
        var chest = inventory(CHEST_SLOT);
        boolean elytraOn = isGlider(chest);
        if (!elytraOn && !isChestplate(chest)) return false;
        if (pairSlot >= 0) {
            var other = inventory(HOTBAR + pairSlot);
            if (elytraOn ? isChestplate(other) : isGlider(other)) return true;
            pairSlot = -1;
        }
        for (int h = 0; h < 9; h++) {
            var other = inventory(HOTBAR + h);
            if (elytraOn ? isChestplate(other) : isGlider(other)) {
                pairSlot = h;
                return true;
            }
        }
        if (ticks - lastClick < MOVE_GAP_TICKS) return false;
        for (int slot = 9; slot < HOTBAR; slot++) {
            var other = inventory(slot);
            if (!(elytraOn ? isChestplate(other) : isGlider(other))) continue;
            int h = spareHotbarSlot();
            if (h < 0 || !mayClick()) return false;
            var packet = new MoveToHotbarSlot(slot, MoveToHotbarAction.values()[h]).packet();
            if (packet != null) sendClientPacket(packet);
            lastClick = ticks;
            return false;
        }
        return false;
    }

    private int spareHotbarSlot() {
        int fallback = -1;
        for (int h = 0; h < 9; h++) {
            if (h == pairSlot) continue;
            var stack = inventory(HOTBAR + h);
            if (stack == null || stack == Container.EMPTY_STACK) return h;
            if (fallback < 0 && !isRocket(stack) && !isGlider(stack) && !isChestplate(stack)
                && stack.getId() != ItemRegistry.TOTEM_OF_UNDYING.id()) fallback = h;
        }
        return fallback;
    }

    private boolean mayClick() {
        return mayClick(teleports.clicksQuiet());
    }

    private boolean mayClick(boolean quiet) {
        var verdict = clickRule.before(ticks, BARITONE.isActive(), quiet);
        if (verdict == ClickRule.Verdict.REFUSE) return false;
        if (verdict == ClickRule.Verdict.RESYNC_THEN_CLICK) wire.jump(false);
        return true;
    }

    private static ItemStack inventory(int slot) {
        var inv = CACHE.getPlayerCache().getPlayerInventory();
        return slot < inv.size() ? inv.get(slot) : Container.EMPTY_STACK;
    }

    private static boolean isGlider(ItemStack stack) {
        return stack != null && stack != Container.EMPTY_STACK && stack.getId() == ItemRegistry.ELYTRA.id() && durability(stack) > ELYTRA_MIN_LEFT;
    }

    private static boolean isRocket(ItemStack stack) {
        return stack != null && stack != Container.EMPTY_STACK && stack.getId() == ItemRegistry.FIREWORK_ROCKET.id();
    }

    private static boolean isChestplate(ItemStack stack) {
        if (stack == null || stack == Container.EMPTY_STACK) return false;
        var data = (ItemData) ItemRegistry.REGISTRY.get(stack.getId());
        return data != null && data.name().endsWith("_chestplate");
    }

    private static int durability(ItemStack stack) {
        var data = (ItemData) ItemRegistry.REGISTRY.get(stack.getId());
        Integer max = data == null ? null : data.components().get(DataComponentTypes.MAX_DAMAGE);
        Integer damage = stack.getDataComponentsOrEmpty().get(DataComponentTypes.DAMAGE);
        return (max == null ? 0 : max) - (damage == null ? 0 : damage);
    }

    private static String where() {
        return String.format("%.0f %.0f %.0f", BOT.getX(), BOT.getY(), BOT.getZ());
    }

    private final class Packets implements SwapPlan.Wire {
        @Override
        public boolean click(boolean toElytra) {
            return swap(toElytra, teleports.clicksQuiet());
        }

        @Override
        public boolean clickBack() {
            return swap(true, false);
        }

        private boolean swap(boolean toElytra, boolean quiet) {
            if (pairSlot < 0) return false;

            if (toElytra && !settling() && !isGlider(inventory(HOTBAR + pairSlot))) return false;
            if (!mayClick(quiet)) return false;
            var packet = new MoveToHotbarSlot(CHEST_SLOT, MoveToHotbarAction.values()[pairSlot]).packet();
            if (packet == null) return false;
            sendClientPacket(packet);
            lastClick = lastChestClick = ticks;
            clickedElytra = toElytra;
            return true;
        }

        @Override
        public void jump(boolean held) {
            sendClientPacket(new ServerboundPlayerInputPacket(false, false, false, false, held, false, false));
        }

        @Override
        public void flushClears() {
            clearHold.burstFlushInto(id -> sendClientPacket(new ServerboundPongPacket(id)));
        }

        @Override
        public void start() {
            sendClientPacket(new ServerboundPlayerCommandPacket(CACHE.getPlayerCache().getEntityId(), PlayerState.START_ELYTRA_FLYING));
        }

        @Override
        public boolean groundFlag() {
            return BOT.isOnGround();
        }

        @Override
        public boolean serverGliding() {
            return serverGliding;
        }
    }
}
