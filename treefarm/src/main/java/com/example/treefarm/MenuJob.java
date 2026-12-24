package com.example.treefarm;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Gửi 1 lệnh rồi bấm lần lượt các ô trong GUI. */
public class MenuJob {
    public enum Result { RUNNING, DONE, FAILED }

    private static final Pattern PRICE = Pattern.compile("\\$\\s*([\\d.,]+[kKmMbB]?)");
    private final List<String> steps;
    private final Set<Integer> dumped = new HashSet<>();
    private int index, delay = 20, waited;

    public MenuJob(String command, List<String> steps) {
        this.steps = steps;
        Minecraft.getInstance().player.connection.sendCommand(command);
    }

    public static double money(String text) {
        String s = text.replace(",", "");
        double mult = switch (Character.toLowerCase(s.charAt(s.length() - 1))) {
            case 'k' -> 1e3;
            case 'm' -> 1e6;
            case 'b' -> 1e9;
            default -> 1;
        };
        try {
            return Double.parseDouble(mult == 1 ? s : s.substring(0, s.length() - 1)) * mult;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public Result tick(Minecraft mc) {
        if (delay > 0) { delay--; return Result.RUNNING; }
        boolean open = mc.screen instanceof AbstractContainerScreen<?> && !(mc.screen instanceof InventoryScreen);
        if (index >= steps.size()) {
            if (open) mc.player.closeContainer();
            return Result.DONE;
        }
        if (!open) return ++waited > 100 ? Result.FAILED : Result.RUNNING;

        AbstractContainerMenu menu = mc.player.containerMenu;
        String step = steps.get(index);
        boolean dump = step.equals("@dump");
        for (Slot slot : menu.slots) {
            ItemStack stack = slot.getItem();
            boolean own = slot.container == mc.player.getInventory();
            if (stack.isEmpty() || own != dump) continue;
            if (dump) {
                if (!stack.is(ItemTags.LOGS) || !dumped.add(slot.index)) continue;
                mc.gameMode.handleInventoryMouseClick(menu.containerId, slot.index, 0, ClickType.QUICK_MOVE, mc.player);
                delay = 3;
                return Result.RUNNING;
            }
            if (!matches(stack, step)) continue;
            mc.gameMode.handleInventoryMouseClick(menu.containerId, slot.index, 0, ClickType.PICKUP, mc.player);
            index++;
            waited = 0;
            delay = 20;
            return Result.RUNNING;
        }
        if (dump) { index++; delay = 10; return Result.RUNNING; }
        if (++waited <= 60) return Result.RUNNING;

        // Không tìm thấy: in nội dung GUI để người dùng sửa config
        mc.player.displayClientMessage(Component.literal("Không tìm thấy bước: " + step), false);
        for (Slot slot : menu.slots) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || slot.container == mc.player.getInventory()) continue;
            mc.player.displayClientMessage(Component.literal(
                    BuiltInRegistries.ITEM.getKey(stack.getItem()) + " | " + stack.getHoverName().getString()), false);
        }
        mc.player.closeContainer();
        return Result.FAILED;
    }

    private static boolean matches(ItemStack stack, String step) {
        String[] parts = step.split("<=", 2);
        String rule = parts[0].trim();
        String value = rule.substring(rule.indexOf(':') + 1);
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        boolean ok;
        if (rule.startsWith("name:")) {
            ok = stack.getHoverName().getString().toLowerCase().contains(value.toLowerCase());
        } else if (rule.startsWith("item:")) {
            ok = id.equals(value);
        } else if (rule.startsWith("mending:")) {
            ok = id.equals(value) && hasMending(stack);
        } else {
            ok = false;
        }
        if (!ok || parts.length == 1) return ok;

        // Có giới hạn giá: không đọc được giá thì KHÔNG mua
        var lore = stack.get(DataComponents.LORE);
        if (lore == null) return false;
        for (Component line : lore.lines()) {
            Matcher m = PRICE.matcher(line.getString());
            if (m.find()) {
                double price = money(m.group(1));
                return price >= 0 && price <= money(parts[1].trim());
            }
        }
        return false;
    }

    public static boolean hasMending(ItemStack stack) {
        return stack.getEnchantments().keySet().stream().anyMatch(e -> e.is(Enchantments.MENDING));
    }
}
