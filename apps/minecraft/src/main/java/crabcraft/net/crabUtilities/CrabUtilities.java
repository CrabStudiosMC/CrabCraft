package crabcraft.net.crabUtilities;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

public final class CrabUtilities extends JavaPlugin {

    private ResourcePackManager resourcePackManager;

    @Override
    public void onEnable() {
        // Config and managers
        saveDefaultConfig();
        this.resourcePackManager = new ResourcePackManager(this);

        // Event listeners
        Bukkit.getPluginManager().registerEvents(new PackJoinListener(this), this);

        // Commands
        PackCommand packCommand = new PackCommand(this);
        getCommand("pack").setExecutor(packCommand);
        getCommand("pack").setTabCompleter(packCommand);

        getLogger().info("CrabUtilities enabled.");
    }

    public ResourcePackManager getResourcePackManager() {
        return resourcePackManager;
    }

    @Override
    public void onDisable() {
        // Plugin shutdown logic
    }
}
