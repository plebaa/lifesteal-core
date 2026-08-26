package net.plebaa.lifestealcore.heart;

import java.util.function.Supplier;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.plebaa.lifestealcore.config.LifeStealSettings;
import net.plebaa.lifestealcore.text.Messages;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

public final class HeartManager {

  public enum TokenResult { CONSUMED, MAX_REACHED }

  public enum WithdrawResult { SUCCESS, INSUFFICIENT_HEARTS }

  private static final float HEALTH_PER_HEART = 2.0F;
  private static final double FALLBACK_BASE_HEALTH = 20.0D;
  private static final byte TOKEN_MARKER = 1;

  private final NamespacedKey tokenKey;
  private final Supplier<LifeStealSettings> settings;
  private volatile ItemStack tokenTemplate;
  private volatile LifeStealSettings templateSource;

  public HeartManager(NamespacedKey tokenKey, Supplier<LifeStealSettings> settings) {
    this.tokenKey = tokenKey;
    this.settings = settings;
    this.templateSource = settings.get();
    this.tokenTemplate = buildTemplate(templateSource);
  }

  public LifeStealSettings settings() {
    return settings.get();
  }

  public int hearts(Player player) {
    AttributeInstance attribute = player.getAttribute(Attribute.GENERIC_MAX_HEALTH);
    double base = attribute != null ? attribute.getBaseValue() : FALLBACK_BASE_HEALTH;
    return (int) Math.round(base / HEALTH_PER_HEART);
  }

  public int setHearts(Player player, int desired) {
    AttributeInstance attribute = player.getAttribute(Attribute.GENERIC_MAX_HEALTH);
    if (attribute == null) {
      return hearts(player);
    }
    int bounded = settings.get().hearts().clamp(desired);
    attribute.setBaseValue(bounded * HEALTH_PER_HEART);
    // Vanilla keeps health above a shrunken maximum on the client until the server re-clamps it.
    if (player.getHealth() > bounded * HEALTH_PER_HEART) {
      player.setHealth(bounded * HEALTH_PER_HEART);
    }
    return bounded;
  }

  public int removeHearts(Player player, int amount) {
    LifeStealSettings.Hearts rules = settings.get().hearts();
    int current = hearts(player);
    int removable = Math.min(amount, current - rules.minimum());
    if (removable <= 0) {
      return 0;
    }
    setHearts(player, current - removable);
    return removable;
  }

  public void handleKill(Player victim, Player killer) {
    LifeStealSettings snapshot = settings.get();
    LifeStealSettings.Hearts rules = snapshot.hearts();
    Messages messages = snapshot.messages();

    int victimHearts = hearts(victim);
    int stolen = Math.min(rules.transferOnKill(), victimHearts - rules.minimum());
    if (stolen > 0) {
      setHearts(victim, victimHearts - stolen);
      victimHearts -= stolen;
      victim.sendMessage(messages.render(messages.killVictim(),
          Placeholder.unparsed("attacker", killer.getName()),
          Placeholder.unparsed("amount", Integer.toString(stolen)),
          Placeholder.unparsed("total", Integer.toString(victimHearts))));
    }

    int killerHearts = hearts(killer);
    int gained = Math.min(rules.transferOnKill(), rules.maximum() - killerHearts);
    if (gained > 0) {
      setHearts(killer, killerHearts + gained);
      killerHearts += gained;
      killer.sendMessage(messages.render(messages.killAttacker(),
          Placeholder.unparsed("victim", victim.getName()),
          Placeholder.unparsed("amount", Integer.toString(gained)),
          Placeholder.unparsed("total", Integer.toString(killerHearts))));
    }
    // Both sides clamp independently near boundaries: elimination triggers even when the killer
    // was already capped and nothing could be taken, closing the free-hearts exploit.
    if (victimHearts <= rules.minimum()) {
      eliminate(victim, snapshot);
    }
  }

  private void eliminate(Player victim, LifeStealSettings snapshot) {
    for (String raw : snapshot.elimination().commands()) {
      String command = raw.replace("%player%", victim.getName())
          .replace("%uuid%", victim.getUniqueId().toString())
          .trim();
      if (!command.isEmpty()) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
      }
    }
    String broadcast = snapshot.elimination().broadcast();
    if (!broadcast.isBlank()) {
      Bukkit.broadcast(snapshot.messages().render(broadcast,
          Placeholder.unparsed("player", victim.getName())));
    }
  }

  public ItemStack createToken(int amount) {
    ItemStack stack = tokenTemplate().clone();
    stack.setAmount(Math.max(1, amount));
    return stack;
  }

  public void giveTokens(Player receiver, int amount) {
    int stackLimit = tokenTemplate().getMaxStackSize();
    while (amount > 0) {
      int batch = Math.min(amount, stackLimit);
      amount -= batch;
      receiver.getInventory().addItem(createToken(batch))
          .values()
          .forEach(leftover -> receiver.getWorld().dropItemNaturally(receiver.getLocation(), leftover));
    }
  }

  public boolean isToken(ItemStack item) {
    if (item == null || item.getType() != tokenTemplate().getType()) {
      return false;
    }
    ItemMeta meta = item.getItemMeta();
    return meta != null && meta.getPersistentDataContainer()
        .getOrDefault(tokenKey, PersistentDataType.BYTE, (byte) 0) == TOKEN_MARKER;
  }

  public TokenResult consumeToken(Player player, ItemStack heldToken) {
    LifeStealSettings snapshot = settings.get();
    LifeStealSettings.Hearts rules = snapshot.hearts();
    Messages messages = snapshot.messages();
    int current = hearts(player);
    if (current >= rules.maximum()) {
      player.sendMessage(messages.render(messages.tokenMaxReached(),
          Placeholder.unparsed("maximum", Integer.toString(rules.maximum()))));
      return TokenResult.MAX_REACHED;
    }
    int granted = Math.min(rules.grantPerToken(), rules.maximum() - current);
    setHearts(player, current + granted);
    heldToken.setAmount(heldToken.getAmount() - 1);
    player.sendMessage(messages.render(messages.tokenConsumed(),
        Placeholder.unparsed("amount", Integer.toString(granted)),
        Placeholder.unparsed("total", Integer.toString(hearts(player)))));
    return TokenResult.CONSUMED;
  }

  public WithdrawResult withdraw(Player player, int amount) {
    LifeStealSettings snapshot = settings.get();
    LifeStealSettings.Hearts rules = snapshot.hearts();
    Messages messages = snapshot.messages();
    int current = hearts(player);
    if (current - amount < rules.minimum()) {
      player.sendMessage(messages.render(messages.withdrawDenied(),
          Placeholder.unparsed("minimum", Integer.toString(rules.minimum()))));
      return WithdrawResult.INSUFFICIENT_HEARTS;
    }
    setHearts(player, current - amount);
    giveTokens(player, amount);
    player.sendMessage(messages.render(messages.withdrawSuccess(),
        Placeholder.unparsed("amount", Integer.toString(amount)),
        Placeholder.unparsed("total", Integer.toString(current - amount))));
    return WithdrawResult.SUCCESS;
  }

  private ItemStack tokenTemplate() {
    LifeStealSettings snapshot = settings.get();
    ItemStack cached = tokenTemplate;
    if (cached == null || templateSource != snapshot) {
      cached = buildTemplate(snapshot);
      tokenTemplate = cached;
      templateSource = snapshot;
    }
    return cached;
  }

  private ItemStack buildTemplate(LifeStealSettings snapshot) {
    LifeStealSettings.Token spec = snapshot.token();
    Messages messages = snapshot.messages();
    ItemStack stack = new ItemStack(spec.material());
    ItemMeta meta = stack.getItemMeta();
    meta.displayName(messages.render(spec.name()));
    if (!spec.lore().isEmpty()) {
      meta.lore(spec.lore().stream().map(messages::render).toList());
    }
    if (spec.glow()) {
      meta.addEnchant(Enchantment.DURABILITY, 1, true);
      meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
    }
    if (spec.customModelData() >= 0) {
      meta.setCustomModelData(spec.customModelData());
    }
    meta.getPersistentDataContainer().set(tokenKey, PersistentDataType.BYTE, TOKEN_MARKER);
    stack.setItemMeta(meta);
    return stack;
  }
}
