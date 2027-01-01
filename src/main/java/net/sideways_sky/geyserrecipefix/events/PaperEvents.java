package net.sideways_sky.geyserrecipefix.events;

import net.minecraft.world.inventory.AbstractContainerMenu;

import net.sideways_sky.geyserrecipefix.Geyser_Recipe_Fix;
import net.sideways_sky.geyserrecipefix.inventories.AnvilSim;
import net.sideways_sky.geyserrecipefix.inventories.SimInventory;
import net.sideways_sky.geyserrecipefix.inventories.SmithingSim;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.inventory.CraftInventoryView;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.entity.HumanEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.SmithingInventory;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import static net.sideways_sky.geyserrecipefix.Geyser_Recipe_Fix.*;

public class PaperEvents implements Listener {

    private static final Set<HumanEntity> forwardSkips = new HashSet<>();

    public static void openForward(HumanEntity player) {
        Bukkit.getScheduler().scheduleSyncDelayedTask(instance, () -> {
            player.closeInventory();
            forwardSkips.add(player);
            try {
                player.openAnvil(null, true);
            } finally {
                forwardSkips.remove(player);
            }
        }, 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public static void onOpenInv(InventoryOpenEvent e){
        if(!Geyser_Recipe_Fix.geyserApi.isBedrockPlayer(e.getPlayer().getUniqueId())){
            return;
        }
        if(forwardSkips.contains(e.getPlayer())){
            forwardSkips.remove(e.getPlayer());
            return;
        }
        if(!(e.getView() instanceof CraftInventoryView<?, ?> craftView)){
            return;
        }
        if((
                e.getInventory().getType() == InventoryType.SMITHING &&
                e.getInventory() instanceof SmithingInventory &&
                SmithingSim.mode.test(e.getPlayer())
        ) || (
                e.getInventory().getType() == InventoryType.ANVIL &&
                e.getInventory() instanceof AnvilInventory &&
                AnvilSim.mode.test(e.getPlayer())
        )){

            AbstractContainerMenu menu = craftView.getHandle();
            SimInventory sim = getSim(e.getPlayer().getUniqueId(), menu.containerId);
            if(sim == null){
                debugInfo("New Sim; Wid:"+menu.containerId);
                sim = e.getInventory().getType() == InventoryType.ANVIL ? new AnvilSim() : new SmithingSim();
            }
            sim.menu = menu;
            putSim(e.getPlayer().getUniqueId(), menu.containerId, sim);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public static void onCloseInv(InventoryCloseEvent e){
        if(!(e.getView() instanceof CraftInventoryView<?, ?> craftView)){
            return;
        }
        AbstractContainerMenu menu = craftView.getHandle();
        SimInventory sim = getSim(e.getPlayer().getUniqueId(), menu.containerId);
        if(sim != null && sim.menu == menu){
            removeSim(e.getPlayer().getUniqueId(), menu.containerId);
        }
    }

    @EventHandler
    public static void onQuit(PlayerQuitEvent e){
        removeAllSims(e.getPlayer().getUniqueId());
        forwardSkips.remove(e.getPlayer());
    }

    // LOWEST so plugins that customise anvil results (custom enchants etc.) see the corrected result.
    @EventHandler(priority = EventPriority.LOWEST)
    public static void onPrepareAnvil(PrepareAnvilEvent e){
        AnvilSim anvilSim = getAnvilSim(e.getView());
        if(anvilSim == null){
            return;
        }
        ItemStack vanillaResult = e.getInventory().getItem(AnvilSim.AnvilSlot.RESULT.backIdx);
        boolean modifiedByEarlierHandler = !isSameItem(e.getResult(), vanillaResult);
        if(anvilSim.syncRenameText(modifiedByEarlierHandler)){
            // Paper applies the event's result after handlers run, so hand it the recomputed one.
            e.setResult(e.getInventory().getItem(AnvilSim.AnvilSlot.RESULT.backIdx));
        }
    }

    // Ensure onlyRenaming is cleared after all PrepareAnvilEvent handlers finish (issue #24).
    @EventHandler(priority = EventPriority.MONITOR)
    public static void onPrepareAnvilMonitor(PrepareAnvilEvent e){
        AnvilSim anvilSim = getAnvilSim(e.getView());
        if(anvilSim == null){
            return;
        }
        if(e.getResult() != null && !e.getResult().isEmpty()){
            anvilSim.clearOnlyRenaming();
        }
    }

    // Defense-in-depth before AnvilMenu#onTake so slot 1 is always consumed when taking a result
    // from the simulated anvil, even if a plugin populated the result asynchronously (issue #24).
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public static void onInventoryClick(InventoryClickEvent e){
        if(e.getRawSlot() != AnvilSim.AnvilSlot.RESULT.backIdx){
            return;
        }
        AnvilSim anvilSim = getAnvilSim(e.getView());
        if(anvilSim == null){
            return;
        }
        anvilSim.ensureSecondSlotConsumed();
    }

    private static AnvilSim getAnvilSim(InventoryView view){
        if(!(view instanceof CraftInventoryView<?, ?> craftView)){
            return null;
        }
        AbstractContainerMenu menu = craftView.getHandle();
        SimInventory sim = getSim(view.getPlayer().getUniqueId(), menu.containerId);
        return (sim instanceof AnvilSim anvilSim && sim.menu == menu) ? anvilSim : null;
    }

    private static boolean isSameItem(ItemStack a, ItemStack b){
        boolean aEmpty = a == null || a.getType().isAir() || a.isEmpty();
        boolean bEmpty = b == null || b.getType().isAir() || b.isEmpty();
        if(aEmpty && bEmpty){
            return true;
        }
        return Objects.equals(a, b);
    }
}
