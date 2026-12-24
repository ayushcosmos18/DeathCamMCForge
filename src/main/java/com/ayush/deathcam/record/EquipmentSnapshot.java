package com.ayush.deathcam.record;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Immutable snapshot of a LivingEntity's 6 equipment slots (hands + armor).
 * Stored on first sight and whenever equipment changes.
 */
public final class EquipmentSnapshot {
    public static final EquipmentSlot[] SLOTS = EquipmentSlot.values();

    private final ItemStack[] stacks;

    private EquipmentSnapshot(ItemStack[] stacks) {
        this.stacks = stacks;
    }

    public static EquipmentSnapshot of(ItemStack[] stacks) {
        ItemStack[] copy = new ItemStack[SLOTS.length];
        for (int i = 0; i < SLOTS.length; i++) {
            ItemStack s = (stacks != null && i < stacks.length && stacks[i] != null) ? stacks[i] : ItemStack.EMPTY;
            copy[i] = s.isEmpty() ? ItemStack.EMPTY : s.copy();
        }
        return new EquipmentSnapshot(copy);
    }

    public static EquipmentSnapshot capture(LivingEntity entity) {
        ItemStack[] copy = new ItemStack[SLOTS.length];
        for (int i = 0; i < SLOTS.length; i++) {
            ItemStack current = entity.getItemBySlot(SLOTS[i]);
            copy[i] = current.isEmpty() ? ItemStack.EMPTY : current.copy();
        }
        return new EquipmentSnapshot(copy);
    }

    public ItemStack get(EquipmentSlot slot) {
        return stacks[slot.ordinal()];
    }

    public boolean matchesEntity(LivingEntity entity) {
        for (int i = 0; i < SLOTS.length; i++) {
            if (!ItemStack.matches(stacks[i], entity.getItemBySlot(SLOTS[i]))) {
                return false;
            }
        }
        return true;
    }

    public int estimateBytes() {
        int bytes = 64 + stacks.length * 8;
        for (ItemStack stack : stacks) {
            if (!stack.isEmpty()) {
                bytes += 96;
            }
        }
        return bytes;
    }
}
