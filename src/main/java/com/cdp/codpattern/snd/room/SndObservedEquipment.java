package com.cdp.codpattern.snd.room;

import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.UUID;

/** Throwable slots normally sync only to their owner. Send the two visible icons to an authorized follower. */
public final class SndObservedEquipment {
    private static final String TARGET = "equipmentTarget";
    private static final String VARIANT = "ThrowableId";

    private SndObservedEquipment() { }

    public static void add(ServerPlayer target, Map<String, ModePlayerValue> values) {
        values.put(TARGET, ModePlayerValue.ofString(target.getUUID().toString()));
        for (int slot = 0; slot < ThrowableInventoryService.SLOT_COUNT; slot++) {
            ItemStack stack = ThrowableInventoryService.getDisplayStack(target, slot);
            if (stack.isEmpty()) continue;
            String prefix = "throwable" + slot;
            values.put(prefix + "Item", ModePlayerValue.ofString(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()));
            values.put(prefix + "Count", ModePlayerValue.ofInt(stack.getCount()));
            if (stack.hasTag() && stack.getTag().contains(VARIANT, Tag.TAG_STRING)) {
                String variant = stack.getTag().getString(VARIANT);
                if (variant.length() <= 512 && ResourceLocation.tryParse(variant) != null)
                    values.put(prefix + "Variant", ModePlayerValue.ofString(variant));
            }
        }
    }

    public static boolean matches(ModeRuntimeStateSnapshot snapshot, UUID target) {
        ModePlayerValue owner = snapshot.playerValues().get(TARGET);
        return owner != null && target.toString().equals(owner.value());
    }

    public static ItemStack throwable(ModeRuntimeStateSnapshot snapshot, int slot) {
        String prefix = "throwable" + slot;
        var values = snapshot.playerValues();
        ModePlayerValue item = values.get(prefix + "Item"), count = values.get(prefix + "Count");
        if (item == null || count == null) return ItemStack.EMPTY;
        ResourceLocation id = ResourceLocation.tryParse(item.value());
        if (id == null) return ItemStack.EMPTY;
        int quantity;
        try { quantity = Integer.parseInt(count.value()); }
        catch (NumberFormatException invalid) { return ItemStack.EMPTY; }
        if (quantity <= 0) return ItemStack.EMPTY;
        ItemStack stack = BuiltInRegistries.ITEM.getOptional(id).map(type -> new ItemStack(type, quantity)).orElse(ItemStack.EMPTY);
        ModePlayerValue variant = values.get(prefix + "Variant");
        if (!stack.isEmpty() && variant != null) stack.getOrCreateTag().putString(VARIANT, variant.value());
        return stack;
    }
}
