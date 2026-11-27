package dev.elytraflight;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.zenith.command.api.Command;
import com.zenith.command.api.CommandCategory;
import com.zenith.command.api.CommandContext;
import com.zenith.command.api.CommandUsage;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static com.zenith.Globals.saveConfigAsync;
import static com.zenith.command.brigadier.ToggleArgumentType.getToggle;
import static com.zenith.command.brigadier.ToggleArgumentType.toggle;

final class ChestSwapCommand extends Command {
    private final ElytraFlightConfig config;
    private final ChestSwapModule swap;

    ChestSwapCommand(ElytraFlightConfig config, ChestSwapModule swap) {
        this.config = config;
        this.swap = swap;
    }

    @Override
    public CommandUsage commandUsage() {
        return CommandUsage.builder()
            .name("chestswap")
            .category(CommandCategory.MODULE)
            .description("Glides on a chestplate, putting the elytra on only for a moment every few ticks.")
            .usageLines("<on/off>", "status", "every <ticks>", "clearance <blocks>", "delay <ticks>")
            .build();
    }

    @Override
    public LiteralArgumentBuilder<CommandContext> register() {
        return command("chestswap")
            .then(argument("toggle", toggle()).executes(c -> {
                config.enabled = getToggle(c, "toggle");
                swap.syncEnabledFromConfig();
                saveConfigAsync();
                c.getSource().getEmbed().title("Chest swap " + toggleStrCaps(config.enabled));
                return OK;
            }))
            .then(literal("status").executes(c -> {
                c.getSource().getEmbed().title("Chest swap").description(status());
                return OK;
            }))
            .then(literal("every").then(argument("ticks", integer(1, 40)).executes(c -> {
                config.everyTicks = getInteger(c, "ticks");
                swap.everyTicks(config.everyTicks);
                saveConfigAsync();
                c.getSource().getEmbed().title("Burst every " + config.everyTicks + " ticks");
                return OK;
            })))
            .then(literal("clearance").then(argument("blocks", integer(0, 512)).executes(c -> {
                config.minClearance = getInteger(c, "blocks");
                saveConfigAsync();
                c.getSource().getEmbed().title("Minimum clearance " + config.minClearance + " blocks");
                return OK;
            })))
            .then(literal("delay").then(argument("ticks", integer(0, 200)).executes(c -> {
                config.glideTicksBeforeSwap = getInteger(c, "ticks");
                saveConfigAsync();
                c.getSource().getEmbed().title("Swap starts after " + config.glideTicksBeforeSwap + " ticks of gliding");
                return OK;
            })));
    }

    private String status() {
        double clearance = swap.clearance();
        return String.join("\n",
            "Enabled: " + config.enabled + (swap.paused() ? " (paused by a plugin)" : ""),
            "Swapping: " + swap.swapping(),
            "Every: " + swap.everyTicks() + " ticks",
            "Min clearance: " + config.minClearance + " blocks",
            "Start delay: " + config.glideTicksBeforeSwap + " ticks",
            "Clearance now: " + (Double.isNaN(clearance) ? "unknown" : String.format("%.0f", clearance)),
            "Pair slot: " + (swap.pairSlot() < 0 ? "none" : String.valueOf(swap.pairSlot() + 1)),
            "Bursts: " + swap.bursts(),
            "Glide flag holds: " + swap.glideHolds());
    }
}
