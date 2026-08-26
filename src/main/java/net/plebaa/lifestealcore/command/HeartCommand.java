package net.plebaa.lifestealcore.command;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.stream.Stream;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.plebaa.lifestealcore.LifeStealCore;
import net.plebaa.lifestealcore.heart.HeartManager;
import net.plebaa.lifestealcore.text.Messages;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

public final class HeartCommand implements CommandExecutor, TabCompleter {

  private static final String ADMIN_PERMISSION_PREFIX = "lifesteal.admin.";
  private static final String USER_PERMISSION = "lifesteal.user";
  private static final String USER_SUBCOMMAND = "withdraw";
  private static final List<String> ADMIN_SUBCOMMANDS = List.of("give", "take", "set", "reload");
  private static final List<String> AMOUNT_SUGGESTIONS = List.of("1", "5", "10", "25");
  private static final List<String> HELP_LAYOUT = List.of(
      "<dark_gray>─────── <gradient:#ff3d3d:#ff9d00><bold>LifeSteal</bold></gradient> ───────",
      "<gray>/lifesteal withdraw</gray> <white><amount></white>",
      "<gray>/lifesteal give</gray> <white><player> <amount></white> <dark_gray>admin</dark_gray>",
      "<gray>/lifesteal take</gray> <white><player> <amount></white> <dark_gray>admin</dark_gray>",
      "<gray>/lifesteal set</gray> <white><player> <amount></white> <dark_gray>admin</dark_gray>",
      "<gray>/lifesteal reload</gray> <dark_gray>admin</dark_gray>");

  private final LifeStealCore plugin;
  private final HeartManager hearts;

  public HeartCommand(LifeStealCore plugin, HeartManager hearts) {
    this.plugin = plugin;
    this.hearts = hearts;
  }

  @Override
  public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
    String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
    switch (sub) {
      case USER_SUBCOMMAND -> handleWithdraw(sender, args);
      case "give", "take", "set" -> handleAdjustment(sender, sub, args);
      case "reload" -> handleReload(sender);
      default -> sendHelp(sender);
    }
    return true;
  }

  private void handleAdjustment(CommandSender sender, String sub, String[] args) {
    Messages messages = hearts.settings().messages();
    if (!sender.hasPermission(ADMIN_PERMISSION_PREFIX + sub)) {
      denyPermission(sender, messages, ADMIN_PERMISSION_PREFIX + sub);
      return;
    }
    if (args.length != 3) {
      messages.send(sender, messages.usageAdmin());
      return;
    }
    Player target = Bukkit.getPlayerExact(args[1]);
    if (target == null) {
      messages.send(sender, messages.playerNotFound(), Placeholder.unparsed("input", args[1]));
      return;
    }
    OptionalInt amount = parsePositiveInt(args[2]);
    if (amount.isEmpty()) {
      messages.send(sender, messages.invalidAmount(), Placeholder.unparsed("input", args[2]));
      return;
    }
    switch (sub) {
      case "give" -> {
        hearts.giveTokens(target, amount.getAsInt());
        messages.send(sender, messages.adminGive(),
            Placeholder.unparsed("player", target.getName()),
            Placeholder.unparsed("amount", Integer.toString(amount.getAsInt())));
      }
      case "take" -> {
        int removed = hearts.removeHearts(target, amount.getAsInt());
        messages.send(sender, messages.adminTake(),
            Placeholder.unparsed("player", target.getName()),
            Placeholder.unparsed("amount", Integer.toString(removed)),
            Placeholder.unparsed("total", Integer.toString(hearts.hearts(target))));
      }
      case "set" -> {
        int applied = hearts.setHearts(target, amount.getAsInt());
        messages.send(sender, messages.adminSet(),
            Placeholder.unparsed("player", target.getName()),
            Placeholder.unparsed("total", Integer.toString(applied)));
      }
      default -> throw new IllegalStateException("Unhandled adjustment subcommand: " + sub);
    }
  }

  private void handleWithdraw(CommandSender sender, String[] args) {
    Messages messages = hearts.settings().messages();
    if (!(sender instanceof Player player)) {
      messages.send(sender, messages.playersOnly());
      return;
    }
    if (!player.hasPermission(USER_PERMISSION)) {
      denyPermission(player, messages, USER_PERMISSION);
      return;
    }
    if (args.length != 2) {
      messages.send(sender, messages.usageWithdraw());
      return;
    }
    OptionalInt amount = parsePositiveInt(args[1]);
    if (amount.isEmpty()) {
      messages.send(sender, messages.invalidAmount(), Placeholder.unparsed("input", args[1]));
      return;
    }
    hearts.withdraw(player, amount.getAsInt());
  }

  private void handleReload(CommandSender sender) {
    Messages messages = hearts.settings().messages();
    if (!sender.hasPermission(ADMIN_PERMISSION_PREFIX + "reload")) {
      denyPermission(sender, messages, ADMIN_PERMISSION_PREFIX + "reload");
      return;
    }
    messages.send(sender, plugin.reloadConfiguration() ? messages.reloaded() : messages.reloadFailed());
  }

  private void sendHelp(CommandSender sender) {
    Messages messages = hearts.settings().messages();
    HELP_LAYOUT.forEach(line -> sender.sendMessage(messages.render(line)));
  }

  private void denyPermission(CommandSender sender, Messages messages, String node) {
    messages.send(sender, messages.noPermission(), Placeholder.unparsed("permission", node));
  }

  @Override
  public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
    if (args.length == 1) {
      return filterByPrefix(visibleSubcommands(sender), args[0]);
    }
    if (args.length == 2 && USER_SUBCOMMAND.equalsIgnoreCase(args[0])) {
      return filterByPrefix(AMOUNT_SUGGESTIONS, args[1]);
    }
    if (isAdminSubcommand(args[0])) {
      if (args.length == 2) {
        return filterByPrefix(onlineNames(), args[1]);
      }
      if (args.length == 3 && !"reload".equalsIgnoreCase(args[0])) {
        return filterByPrefix(AMOUNT_SUGGESTIONS, args[2]);
      }
    }
    return List.of();
  }

  private List<String> visibleSubcommands(CommandSender sender) {
    return Stream.concat(
            ADMIN_SUBCOMMANDS.stream().filter(sub -> sender.hasPermission(ADMIN_PERMISSION_PREFIX + sub)),
            Stream.of(USER_SUBCOMMAND).filter(ignored -> sender.hasPermission(USER_PERMISSION)))
        .sorted()
        .toList();
  }

  private static boolean isAdminSubcommand(String raw) {
    return ADMIN_SUBCOMMANDS.contains(raw.toLowerCase(Locale.ROOT));
  }

  private static List<String> onlineNames() {
    return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
  }

  private static List<String> filterByPrefix(Collection<String> candidates, String input) {
    String prefix = input.toLowerCase(Locale.ROOT);
    return candidates.stream()
        .filter(candidate -> candidate.toLowerCase(Locale.ROOT).startsWith(prefix))
        .toList();
  }

  private static OptionalInt parsePositiveInt(String raw) {
    try {
      int parsed = Integer.parseInt(raw);
      return parsed > 0 ? OptionalInt.of(parsed) : OptionalInt.empty();
    } catch (NumberFormatException malformed) {
      return OptionalInt.empty();
    }
  }
}
