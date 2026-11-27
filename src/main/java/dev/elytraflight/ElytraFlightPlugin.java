package dev.elytraflight;

import com.zenith.plugin.api.Plugin;
import com.zenith.plugin.api.PluginAPI;
import com.zenith.plugin.api.ZenithProxyPlugin;

@Plugin(
    id = BuildConstants.PLUGIN_ID,
    version = BuildConstants.VERSION,
    description = "Elytra chest swap: glide on a chestplate without wearing out the elytra",
    authors = {"CaptainParis"},
    mcVersions = {BuildConstants.MC_VERSION}
)
public class ElytraFlightPlugin implements ZenithProxyPlugin {
    @Override
    public void onLoad(PluginAPI api) {
        var config = api.registerConfig(BuildConstants.PLUGIN_ID, ElytraFlightConfig.class);
        var swap = new ChestSwapModule(config, api.getLogger());
        api.registerModule(swap);
        api.registerCommand(new ChestSwapCommand(config, swap));
    }
}
