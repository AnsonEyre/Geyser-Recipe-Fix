package net.sideways_sky.geyserrecipefix.inventories;

import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AnvilMenu;
import org.bukkit.Material;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Player;

import org.bukkit.inventory.meta.ItemMeta;
import net.sideways_sky.geyserrecipefix.config.WorkstationMode;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class AnvilSim extends SimInventory {
    public static WorkstationMode mode;
    public static boolean forwardEnabled;

    private static final Field ONLY_RENAMING_FIELD;
    static {
        Field field = null;
        try {
            field = AnvilMenu.class.getDeclaredField("onlyRenaming");
            field.setAccessible(true);
        } catch (ReflectiveOperationException ignored) {
            // Fall back to repairItemCountCost safeguard if a future server renames the field.
        }
        ONLY_RENAMING_FIELD = field;
    }

    public enum AnvilSlot {
        FIRST(10, 0),
        SECOND(13, 1),
        RESULT(16, 2),
        COST(25, -1),
        FORWARD(26, -1);

        public final int frontIdx;
        public final int backIdx;
        AnvilSlot(int front, int back) {
            this.frontIdx = front;
            this.backIdx = back;
        }

        public static AnvilSlot getFromFrontIdx(int i){
            for (AnvilSlot slot : values()){
                if(slot.frontIdx == i){
                    return slot;
                }
            }
            return null;
        }
        public static AnvilSlot getFromBackIdx(int i){
            for (AnvilSlot slot : values()){
                if(slot.backIdx == i){
                    return slot;
                }
            }
            return null;
        }
    }

    protected static final int backSize = 39;
    protected static final int backTopSize = 3; // backSize - playerInvSize

    public AnvilSim() {
        super(backSize);
    }

    @Override
    protected List<ItemStack> getFront(List<ItemStack> items) {
        List<ItemStack> res = new ArrayList<>();
        for (int i = 0; i < frontTopSize; i++) {
            AnvilSlot slot = AnvilSlot.getFromFrontIdx(i);
            if(slot == AnvilSlot.COST){
                res.add(filler);
                continue;
            }
            if(slot == AnvilSlot.FORWARD){
                res.add(forwardEnabled ? new ItemStack.Builder().type(ItemTypes.ANVIL).build() : filler);
                continue;
            }
            res.add( slot == null ? filler : items.get(slot.backIdx));
        }
        return res;
    }

    @Override
    public int getBackIdxFromFrontIdx(int frontIdx) {
        if(frontIdx >= frontTopSize ){
            return frontIdx - (frontTopSize - backTopSize); //idx in player inventory
        }
        AnvilSlot slot = AnvilSlot.getFromFrontIdx(frontIdx);
        if(slot == AnvilSlot.COST){return -1;}
        if(slot == AnvilSlot.FORWARD){
            return forwardEnabled ? -2 : -1;
        }
        return slot == null ? -1 : slot.backIdx;
    }

    @Override
    public int getFrontIdxFromBackIdx(int backIdx) {
        if(backIdx >= backTopSize){
            return backIdx + (frontTopSize - backTopSize); //idx in player inventory
        }
        AnvilSlot slot = AnvilSlot.getFromBackIdx(backIdx);
        return slot == null ? -1 : slot.frontIdx;
    }

    public void setCost(int cost, Player player){
        ServerPlayer serverPlayer = ((CraftPlayer) player).getHandle();
        AnvilMenu advMenu = (AnvilMenu) menu;
        boolean canTake = advMenu.getSlot(advMenu.getResultSlot()).mayPickup(serverPlayer);
        serverPlayer.containerSynchronizer.sendSlotChange(menu, AnvilSlot.COST.backIdx, CraftItemStack.asNMSCopy(getCostIndicator(cost, canTake)));
    }
    /**
     * Keeps an item's custom name when it goes through the simulated anvil (issue #19) and
     * prevents vanilla's {@code onlyRenaming} flag from skipping second-slot consumption in
     * {@link AnvilMenu#onTake} (issue #24).
     * <p>
     * Vanilla treats a blank rename box plus a custom-named input as "remove the name", setting
     * {@code onlyRenaming = true} whenever no vanilla repair/enchant occurred. Plugins that apply
     * custom enchants in {@code PrepareAnvilEvent} then leave {@code onlyRenaming == true}, which
     * causes {@code AnvilMenu#onTake} to leave slot 1 unconsumed (duplicating the book/item).
     *
     * @return true if the result was recomputed
     */
    public boolean syncRenameText(){
        return syncRenameText(false);
    }

    /**
     * Syncs {@link AnvilMenu#itemName} with slot 0 and clears {@code onlyRenaming}.
     *
     * @param preserveCustomResult when true, an earlier listener has already replaced the
     *                             event result/cost, so {@link AnvilMenu#createResult()} is
     *                             not re-run to avoid clobbering it
     * @return true if the result was recomputed
     */
    public boolean syncRenameText(boolean preserveCustomResult){
        if(!(menu instanceof AnvilMenu anvil)){
            return false;
        }
        net.minecraft.world.item.ItemStack input = anvil.getSlot(AnvilSlot.FIRST.backIdx).getItem();
        boolean hasCustomName = input.has(DataComponents.CUSTOM_NAME);
        String desired = hasCustomName ? input.getHoverName().getString() : null;

        // Vanilla treats a blank/whitespace custom name (including non-breaking spaces or
        // sprite-only components) as a name removal regardless of itemName, adding +1 cost,
        // stripping CUSTOM_NAME, and setting onlyRenaming = true.
        if(hasCustomName && isBlankName(desired)){
            anvil.itemName = null;
            if(preserveCustomResult){
                clearOnlyRenaming(anvil);
                return false;
            }
            net.minecraft.network.chat.Component blankName = input.get(DataComponents.CUSTOM_NAME);
            input.remove(DataComponents.CUSTOM_NAME);
            try {
                anvil.createResult();
            } finally {
                input.set(DataComponents.CUSTOM_NAME, blankName);
            }
            net.minecraft.world.item.ItemStack result = anvil.getSlot(AnvilSlot.RESULT.backIdx).getItem();
            if(!result.isEmpty()){
                result.set(DataComponents.CUSTOM_NAME, blankName);
            }
            clearOnlyRenaming(anvil);
            return true;
        }

        if(Objects.equals(desired, anvil.itemName) && !isOnlyRenaming(anvil)){
            return false;
        }
        anvil.itemName = desired;
        if(preserveCustomResult){
            clearOnlyRenaming(anvil);
            return false;
        }
        anvil.createResult();
        clearOnlyRenaming(anvil);
        return true;
    }

    /**
     * Clears vanilla's {@code onlyRenaming} flag on this simulated anvil (which has no rename box).
     */
    public void clearOnlyRenaming(){
        if(menu instanceof AnvilMenu anvil){
            clearOnlyRenaming(anvil);
        }
    }

    /**
     * Ensures taking the result slot will consume the second input slot when present (issue #24).
     * Clears {@code onlyRenaming}, falling back to {@link AnvilMenu#repairItemCountCost} only if
     * the private field is unavailable on a future server build.
     */
    public void ensureSecondSlotConsumed(){
        if(!(menu instanceof AnvilMenu anvil)){
            return;
        }
        if(clearOnlyRenaming(anvil)){
            return;
        }
        net.minecraft.world.item.ItemStack second = anvil.getSlot(AnvilSlot.SECOND.backIdx).getItem();
        net.minecraft.world.item.ItemStack result = anvil.getSlot(AnvilSlot.RESULT.backIdx).getItem();
        if(!second.isEmpty() && !result.isEmpty() && anvil.repairItemCountCost <= 0){
            anvil.repairItemCountCost = second.getCount();
        }
    }

    private static boolean isOnlyRenaming(AnvilMenu anvil){
        if(ONLY_RENAMING_FIELD == null){
            return false;
        }
        try {
            return ONLY_RENAMING_FIELD.getBoolean(anvil);
        } catch (IllegalAccessException ignored) {
            return false;
        }
    }

    private static boolean clearOnlyRenaming(AnvilMenu anvil){
        if(ONLY_RENAMING_FIELD == null){
            return false;
        }
        try {
            ONLY_RENAMING_FIELD.setBoolean(anvil, false);
            return true;
        } catch (IllegalAccessException ignored) {
            return false;
        }
    }

    private static boolean isBlankName(String name){
        if(name == null || name.isEmpty()){
            return true;
        }
        for(int i = 0; i < name.length(); i++){
            char c = name.charAt(i);
            if(!Character.isWhitespace(c) && !Character.isSpaceChar(c)){
                return false;
            }
        }
        return true;
    }

    private org.bukkit.inventory.ItemStack getCostIndicator(int cost, boolean canTake){
        if(cost <= 0){
            return bukkitFiller;
        }

        org.bukkit.inventory.ItemStack indicator = new org.bukkit.inventory.ItemStack(canTake ? Material.LIME_STAINED_GLASS : Material.RED_STAINED_GLASS);
        ItemMeta indicatorMeta = indicator.getItemMeta();
        indicatorMeta.displayName(Component.translatable("container.repair.cost", "Enchantment Cost: %1$s", Component.text(cost)).style(Style.style(canTake ? NamedTextColor.GREEN : NamedTextColor.RED)));
        indicator.setItemMeta(indicatorMeta);
        return indicator;
    }
}
