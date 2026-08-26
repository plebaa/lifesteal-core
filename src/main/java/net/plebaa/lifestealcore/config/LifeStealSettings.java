package net.plebaa.lifestealcore.config;

import java.util.List;
import java.util.Optional;
import net.plebaa.lifestealcore.text.Messages;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

public record LifeStealSettings(Hearts hearts, Token token, Elimination elimination, Messages messages) {

  public static LifeStealSettings load(FileConfiguration config) {
    return new LifeStealSettings(
        Hearts.load(section(config, "settings.hearts")),
        Token.load(section(config, "token")),
        Elimination.load(section(config, "elimination")),
        Messages.load(section(config, "messages")));
  }

  private static ConfigurationSection section(FileConfiguration config, String path) {
    return Optional.ofNullable(config.getConfigurationSection(path))
        .orElseThrow(() -> new IllegalArgumentException("Missing configuration section: " + path));
  }

  public record Hearts(int starting, int minimum, int maximum, int transferOnKill, int grantPerToken) {

    private static final int DEFAULT_STARTING = 10;
    private static final int DEFAULT_MINIMUM = 5;
    private static final int DEFAULT_MAXIMUM = 40;
    private static final int DEFAULT_TRANSFER_ON_KILL = 1;
    private static final int DEFAULT_GRANT_PER_TOKEN = 1;

    public Hearts {
      if (minimum < 1) {
        throw new IllegalArgumentException("settings.hearts.minimum must be >= 1, got " + minimum);
      }
      if (maximum < minimum) {
        throw new IllegalArgumentException(
            "settings.hearts.maximum must be >= minimum, got " + maximum + " < " + minimum);
      }
      starting = clamp(starting);
      transferOnKill = Math.max(1, transferOnKill);
      grantPerToken = Math.max(1, grantPerToken);
    }

    public int clamp(int value) {
      return Math.max(minimum, Math.min(maximum, value));
    }

    private static Hearts load(ConfigurationSection section) {
      return new Hearts(
          section.getInt("starting", DEFAULT_STARTING),
          section.getInt("minimum", DEFAULT_MINIMUM),
          section.getInt("maximum", DEFAULT_MAXIMUM),
          section.getInt("transfer-on-kill", DEFAULT_TRANSFER_ON_KILL),
          section.getInt("grant-per-token", DEFAULT_GRANT_PER_TOKEN));
    }
  }

  public record Token(Material material, boolean glow, int customModelData, String name, List<String> lore) {

    public Token {
      lore = List.copyOf(lore);
    }

    private static Token load(ConfigurationSection section) {
      String materialName = section.getString("material", "RED_DYE");
      Material material = Optional.ofNullable(Material.matchMaterial(materialName))
          .orElseThrow(() -> new IllegalArgumentException("token.material is not a valid material: " + materialName));
      return new Token(
          material,
          section.getBoolean("glow", true),
          section.getInt("custom-model-data", -1),
          section.getString("name", "<red><bold>Heart</bold></red>"),
          section.getStringList("lore"));
    }
  }

  public record Elimination(String broadcast, List<String> commands) {

    public Elimination {
      commands = List.copyOf(commands);
    }

    private static Elimination load(ConfigurationSection section) {
      return new Elimination(
          section.getString("broadcast", ""),
          section.getStringList("commands"));
    }
  }
}
