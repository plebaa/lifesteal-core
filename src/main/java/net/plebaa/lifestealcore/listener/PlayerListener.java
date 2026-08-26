package net.plebaa.lifestealcore.listener;

import net.plebaa.lifestealcore.heart.HeartManager;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

public final class PlayerListener implements Listener {

  private final HeartManager hearts;

  public PlayerListener(HeartManager hearts) {
    this.hearts = hearts;
  }

  // HIGH + ignoreCancelled: mutate before MONITOR observers, never act on deaths another plugin revoked.
  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onPlayerDeath(PlayerDeathEvent event) {
    Player victim = event.getEntity();
    Player killer = victim.getKiller();
    // Self-inflicted deaths (e.g. own tipped arrow) still report a killer; they must never transfer hearts.
    if (killer == null || killer.getUniqueId().equals(victim.getUniqueId())) {
      return;
    }
    hearts.handleKill(victim, killer);
  }

  @EventHandler(priority = EventPriority.LOW)
  public void onTokenUse(PlayerInteractEvent event) {
    Action action = event.getAction();
    if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
      return;
    }
    if (event.useItemInHand() == Event.Result.DENY) {
      return;
    }
    // Both hands fire for one click; skip the off-hand echo when the main hand already consumed a token,
    // otherwise dual wielding would burn two tokens per click.
    if (event.getHand() == EquipmentSlot.OFF_HAND
        && hearts.isToken(event.getPlayer().getInventory().getItemInMainHand())) {
      return;
    }
    ItemStack held = event.getItem();
    if (!hearts.isToken(held)) {
      return;
    }
    event.setCancelled(true);
    hearts.consumeToken(event.getPlayer(), held);
  }

  @EventHandler(priority = EventPriority.NORMAL)
  public void onPlayerJoin(PlayerJoinEvent event) {
    Player player = event.getPlayer();
    hearts.setHearts(player, player.hasPlayedBefore()
        ? hearts.hearts(player)
        : hearts.settings().hearts().starting());
  }
}
