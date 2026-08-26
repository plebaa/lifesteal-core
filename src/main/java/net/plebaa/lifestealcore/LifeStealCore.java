package net.plebaa.lifestealcore;

import java.util.Objects;
import net.plebaa.lifestealcore.command.HeartCommand;
import net.plebaa.lifestealcore.config.LifeStealSettings;
import net.plebaa.lifestealcore.heart.HeartManager;
import net.plebaa.lifestealcore.listener.PlayerListener;
import org.bukkit.NamespacedKey;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class LifeStealCore extends JavaPlugin {

  private volatile LifeStealSettings settings;
  private HeartManager heartManager;

  @Override
  public void onEnable() {
    saveDefaultConfig();

    try {
      settings = LifeStealSettings.load(getConfig());
    } catch (IllegalArgumentException rejected) {
      getSLF4JLogger().error("Invalid configuration, disabling plugin: {}", rejected.getMessage());
      getServer().getPluginManager().disablePlugin(this);
      return;
    }

    heartManager = new HeartManager(new NamespacedKey(this, "heart_token"), this::settings);
    getServer().getPluginManager().registerEvents(new PlayerListener(heartManager), this);

    PluginCommand command = Objects.requireNonNull(getCommand("lifesteal"),
        "plugin.yml must declare the 'lifesteal' command");
    HeartCommand handler = new HeartCommand(this, heartManager);
    command.setExecutor(handler);
    command.setTabCompleter(handler);

    LifeStealSettings.Hearts rules = settings.hearts();
    getSLF4JLogger().info("Heart economy active ({}-{} hearts, {} per kill)",
        rules.minimum(), rules.maximum(), rules.transferOnKill());
  }

  public LifeStealSettings settings() {
    return settings;
  }

  public boolean reloadConfiguration() {
    reloadConfig();
    try {
      // Atomic swap: concurrent readers observe either the full old snapshot or the full new one.
      settings = LifeStealSettings.load(getConfig());
      return true;
    } catch (IllegalArgumentException rejected) {
      getSLF4JLogger().error("Rejected configuration, keeping previous state: {}", rejected.getMessage());
      return false;
    }
  }
}
