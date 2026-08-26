package net.plebaa.lifestealcore.text;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.ConfigurationSection;

public record Messages(
    Component prefix,
    String noPermission,
    String playerNotFound,
    String playersOnly,
    String invalidAmount,
    String usageAdmin,
    String usageWithdraw,
    String killAttacker,
    String killVictim,
    String tokenConsumed,
    String tokenMaxReached,
    String withdrawSuccess,
    String withdrawDenied,
    String adminGive,
    String adminTake,
    String adminSet,
    String reloaded,
    String reloadFailed) {

  private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

  private static final String DEFAULT_PREFIX =
      "<dark_gray>[<gradient:#ff3d3d:#ff9d00>Lifesteal</gradient><dark_gray>] ";

  public void send(Audience recipient, String template, TagResolver... resolvers) {
    recipient.sendMessage(render(template, resolvers));
  }

  public Component render(String template, TagResolver... resolvers) {
    TagResolver[] pipeline = new TagResolver[resolvers.length + 1];
    pipeline[0] = Placeholder.component("prefix", prefix);
    System.arraycopy(resolvers, 0, pipeline, 1, resolvers.length);
    return MINI_MESSAGE.deserialize(template, pipeline);
  }

  public static Messages load(ConfigurationSection section) {
    return new Messages(
        MINI_MESSAGE.deserialize(section.getString("prefix", DEFAULT_PREFIX)),
        section.getString("no-permission", "<red>Missing permission:</red> <gray><permission></gray>"),
        section.getString("player-not-found", "<red>No online player named</red> <gray><input></gray><red>.</red>"),
        section.getString("players-only", "<red>Only players can run this command.</red>"),
        section.getString("invalid-amount", "<red>Not a positive whole number:</red> <gray><input></gray>"),
        section.getString("usage-admin",
            "<gray>Usage:</gray> <white>/lifesteal <give|take|set> <player> <amount></white>"),
        section.getString("usage-withdraw",
            "<gray>Usage:</gray> <white>/lifesteal withdraw <amount></white>"),
        section.getString("kill-attacker",
            "<green>You claimed</green> <red><amount> ❤</red> <gray>from</gray> <white><victim></white> "
                + "<dark_gray>(<total> ❤)</dark_gray>"),
        section.getString("kill-victim",
            "<red><attacker> claimed</red> <red><amount> ❤</red> <gray>from you</gray> "
                + "<dark_gray>(<total> ❤)</dark_gray>"),
        section.getString("token-consumed",
            "<green>Consumed a heart:</green> <red>+<amount> ❤</red> <dark_gray>(<total> ❤)</dark_gray>"),
        section.getString("token-max-reached",
            "<red>You already reached</red> <white><maximum> ❤</white><red>.</red>"),
        section.getString("withdraw-success",
            "<gray>Withdrew</gray> <red><amount> ❤</red> <dark_gray>(<total> ❤ remaining)</dark_gray>"),
        section.getString("withdraw-denied",
            "<red>You cannot fall below</red> <white><minimum> ❤</white><red>.</red>"),
        section.getString("admin-give",
            "<gray>Gave</gray> <white><amount> ❤</white> <gray>to</gray> <white><player></white><gray>.</gray>"),
        section.getString("admin-take",
            "<gray>Removed</gray> <white><amount> ❤</white> <gray>from</gray> <white><player></white> "
                + "<dark_gray>(now <total> ❤)</dark_gray>"),
        section.getString("admin-set",
            "<gray>Set</gray> <white><player></white> <gray>to</gray> <white><total> ❤</white><gray>.</gray>"),
        section.getString("reloaded", "<green>Configuration reloaded.</green>"),
        section.getString("reload-failed", "<red>Reload failed, keeping previous configuration.</red>"));
  }
}
