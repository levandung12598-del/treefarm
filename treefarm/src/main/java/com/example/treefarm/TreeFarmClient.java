package com.example.treefarm;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class TreeFarmClient implements ClientModInitializer {
    private static final int AXE = 0, FOOD = 1, XP = 2; // ô hotbar 1, 2, 3
    private static final int OFFHAND = 40;

    private final Set<BlockPos> blacklist = new HashSet<>();
    private final Set<Integer> ignoredItems = new HashSet<>();
    private Config config;
    private Pattern sellPattern;
    private boolean running, eating, repairing;
    private MenuJob job;
    private Runnable onFail;
    private BlockPos target;
    private int wait, targetTicks, itemTicks, itemId, sellWindow, buyTries, sellFails, repairThrows;
    private long ticks, nextRtp;
    private double pendingPay;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                literal("treefarm")
                        .then(literal("start").executes(c -> { start(); return 1; }))
                        .then(literal("stop").executes(c -> { stop("Đã dừng"); return 1; }))));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> onMessage(message.getString()));
    }

    private void start() {
        try {
            config = Config.load();
            sellPattern = Pattern.compile(config.sellRegex);
        } catch (Exception e) {
            say("Lỗi config: " + e.getMessage());
            return;
        }
        running = true;
        eating = repairing = false;
        job = null;
        target = null;
        wait = 10;
        buyTries = sellFails = repairThrows = sellWindow = 0;
        pendingPay = 0;
        nextRtp = 0;
        blacklist.clear();
        ignoredItems.clear();
        say("Đã bật (đọc lại config). Gõ /treefarm stop để dừng.");
    }

    private void stop(String reason) {
        running = false;
        job = null;
        release(Minecraft.getInstance());
        say(reason);
    }

    private void say(String text) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(Component.literal("[TreeFarm] " + text), false);
    }

    private void onMessage(String text) {
        if (!running || sellWindow <= 0 || config.payTarget.isBlank()) return;
        Matcher m = sellPattern.matcher(text);
        if (!m.find()) return;
        double amount = MenuJob.money(m.group(1));
        if (amount <= 0) return;
        pendingPay = Math.min(config.payMax, Math.floor(amount * config.payPercent / 100.0));
        sellWindow = 0; // chỉ tính 1 lần cho mỗi lượt bán
    }

    private void release(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyAttack.setDown(false);
        mc.options.keyUse.setDown(false);
    }

    private void tick(Minecraft mc) {
        if (!running) return;
        ticks++;
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) { running = false; release(mc); return; }
        if (!p.isAlive()) { stop("Bạn đã chết, bot dừng."); return; }
        if (sellWindow > 0) sellWindow--;

        if (job != null) {
            release(mc);
            MenuJob.Result result = job.tick(mc);
            if (result == MenuJob.Result.RUNNING) return;
            job = null;
            wait = 30;
            if (result == MenuJob.Result.FAILED && onFail != null) onFail.run();
            return;
        }
        if (mc.screen != null) { release(mc); return; } // người chơi đang mở GUI/chat
        if (wait > 0) { wait--; release(mc); return; }
        if (eat(mc, p) || repair(mc, p)) return;

        if (pendingPay >= 1) {
            run("pay " + config.payTarget + " " + (long) pendingPay, config.paySteps,
                    () -> say("Pay có thể đã lỗi, hãy kiểm tra."));
            pendingPay = 0;
            return;
        }
        if (!equipAxe(mc, p)) return;

        int logs = 0;
        for (ItemStack s : p.getInventory().getNonEquipmentItems()) if (s.is(ItemTags.LOGS)) logs += s.getCount();
        boolean full = p.getInventory().getFreeSlot() == -1;
        if (logs < config.sellAtLogs && !full) sellFails = 0;
        if (logs > 0 && (logs >= config.sellAtLogs || full)) {
            if (++sellFails > 3) { stop("Bán 3 lần không được, kiểm tra sellCommand/sellSteps."); return; }
            release(mc);
            sellWindow = 600;
            run(config.sellCommand, config.sellSteps, () -> say("Bán thất bại."));
            return;
        }
        farm(mc, p);
    }

    private void run(String command, java.util.List<String> steps, Runnable fail) {
        release(Minecraft.getInstance());
        onFail = fail;
        job = new MenuJob(command, steps);
    }

    private void buy(String command, java.util.List<String> steps, String what) {
        if (command.isBlank() || steps.isEmpty()) { stop("Chưa cấu hình mua " + what + "."); return; }
        if (++buyTries > 3) { stop("Mua " + what + " 3 lần không được, dừng để tránh mất tiền."); return; }
        run(command, steps, () -> say("Mua " + what + " thất bại."));
        wait = 0;
    }

    /** Tìm món đồ và chuyển về ô hotbar. Trả về false nếu không có. */
    private boolean toHotbar(Minecraft mc, LocalPlayer p, int hotbar, Predicate<ItemStack> test) {
        if (test.test(p.getInventory().getItem(hotbar))) return true;
        for (int i = 0; i < 36; i++) {
            if (!test.test(p.getInventory().getItem(i))) continue;
            swap(mc, p, i < 9 ? 36 + i : i, hotbar);
            return true;
        }
        return false;
    }

    private void swap(Minecraft mc, LocalPlayer p, int menuSlot, int button) {
        mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, menuSlot, button, ClickType.SWAP, p);
        wait = 5;
    }

    private static boolean isAxe(ItemStack s) {
        return s.is(ItemTags.AXES) && MenuJob.hasMending(s);
    }

    private boolean equipAxe(Minecraft mc, LocalPlayer p) {
        if (isAxe(p.getOffhandItem())) { swap(mc, p, 36 + AXE, OFFHAND); return false; }
        if (!toHotbar(mc, p, AXE, TreeFarmClient::isAxe)) {
            buy(config.axeCommand, config.axeSteps, "rìu Mending");
            return false;
        }
        p.getInventory().setSelectedSlot(AXE);
        return true;
    }

    private boolean eat(Minecraft mc, LocalPlayer p) {
        int food = p.getFoodData().getFoodLevel();
        if (eating && food >= 19) { eating = false; release(mc); wait = 5; return true; }
        if (!eating && food > config.eatAtFood) return false;
        Predicate<ItemStack> edible = s -> s.has(DataComponents.FOOD) && !s.is(Items.ROTTEN_FLESH)
                && !s.is(Items.SPIDER_EYE) && !s.is(Items.POISONOUS_POTATO) && !s.is(Items.PUFFERFISH)
                && !s.is(Items.CHORUS_FRUIT);
        if (!toHotbar(mc, p, FOOD, edible)) { stop("Hết thức ăn."); return true; }
        release(mc);
        eating = true;
        p.getInventory().setSelectedSlot(FOOD);
        p.setXRot(-60); // ngước lên để không bấm nhầm vào block
        mc.options.keyUse.setDown(true);
        return true;
    }

    private boolean repair(Minecraft mc, LocalPlayer p) {
        ItemStack off = p.getOffhandItem();
        if (!repairing) {
            ItemStack axe = p.getInventory().getItem(AXE);
            if (!isAxe(axe) || axe.getMaxDamage() - axe.getDamageValue() > config.repairBelow) return false;
            repairing = true;
            repairThrows = 0;
        }
        release(mc);
        if (!isAxe(off)) { // đưa rìu sang tay phụ để Mending nhận EXP
            if (isAxe(p.getInventory().getItem(AXE))) swap(mc, p, 36 + AXE, OFFHAND);
            else repairing = false;
            return true;
        }
        if (off.getDamageValue() <= 10) {
            repairing = false;
            swap(mc, p, 36 + AXE, OFFHAND);
            return true;
        }
        if (!toHotbar(mc, p, XP, s -> s.is(Items.EXPERIENCE_BOTTLE))) {
            buy(config.xpCommand, config.xpSteps, "chai EXP");
            return true;
        }
        buyTries = 0;
        if (++repairThrows > 600) { stop("Ném quá nhiều chai mà rìu chưa đầy."); return true; }
        p.getInventory().setSelectedSlot(XP);
        p.setXRot(90);
        mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
        wait = 3;
        return true;
    }

    // ---------- Chặt cây ----------

    private void farm(Minecraft mc, LocalPlayer p) {
        buyTries = 0;
        if (target != null && !mc.level.getBlockState(target).is(BlockTags.LOGS)) target = null;
        if (target != null && ++targetTicks > 300) { blacklist.add(target); target = null; }
        boolean inReach = target != null && p.getEyePosition().distanceTo(Vec3.atCenterOf(target)) <= 4.3;

        if (!inReach) { // nhặt gỗ rơi gần đó trước
            var drops = mc.level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(6, 2, 6),
                    e -> e.getItem().is(ItemTags.LOGS) && !ignoredItems.contains(e.getId()));
            if (!drops.isEmpty()) {
                ItemEntity drop = drops.get(0);
                if (itemId != drop.getId()) { itemId = drop.getId(); itemTicks = 0; }
                if (++itemTicks > 80) ignoredItems.add(itemId);
                walk(mc, p, drop.position().add(0, 0.2, 0));
                return;
            }
        }
        if (target == null) {
            target = findTree(mc, p);
            targetTicks = 0;
            if (target == null) {
                release(mc);
                if (ticks < nextRtp) return;
                nextRtp = ticks + 600;
                blacklist.clear();
                ignoredItems.clear();
                run(config.rtpCommand, config.rtpSteps, () -> say("RTP thất bại."));
                wait = 0;
            }
            return;
        }
        if (inReach) {
            look(p, Vec3.atCenterOf(target));
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            attack(mc);
        } else {
            walk(mc, p, Vec3.atCenterOf(target));
        }
    }

    /** Giữ chuột trái chỉ khi tâm ngắm vào gỗ hoặc lá (cửa sổ game phải đang focus). */
    private void attack(Minecraft mc) {
        boolean ok = false;
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            BlockState state = mc.level.getBlockState(hit.getBlockPos());
            ok = state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES);
        }
        mc.options.keyAttack.setDown(ok);
    }

    private void look(LocalPlayer p, Vec3 to) {
        Vec3 d = to.subtract(p.getEyePosition());
        p.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
        p.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
    }

    private void walk(Minecraft mc, LocalPlayer p, Vec3 to) {
        look(p, to);
        Vec3 d = to.subtract(p.position());
        double len = Math.max(0.01, Math.hypot(d.x, d.z));
        BlockPos ahead = BlockPos.containing(p.getX() + d.x / len, p.getY(), p.getZ() + d.z / len);
        boolean drop = true;
        for (int i = 0; i <= 4; i++) {
            BlockState s = mc.level.getBlockState(ahead.below(i));
            if (s.is(net.minecraft.world.level.block.Blocks.LAVA)) break;
            if (!s.isAir()) { drop = false; break; }
        }
        if (drop) { // vực hoặc lava: bỏ mục tiêu
            release(mc);
            if (target != null) blacklist.add(target);
            target = null;
            ignoredItems.add(itemId);
            return;
        }
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(p.horizontalCollision || p.isInWater());
        attack(mc);
    }

    private BlockPos findTree(Minecraft mc, LocalPlayer p) {
        BlockPos origin = p.blockPosition(), best = null;
        int r = config.searchRadius;
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-r, -3, -r), origin.offset(r, 5, r))) {
            if (!mc.level.getBlockState(pos).is(BlockTags.LOGS) || blacklist.contains(pos)) continue;
            if (best != null && pos.distSqr(origin) >= best.distSqr(origin)) continue;
            if (isNaturalTree(mc, pos)) best = pos.immutable();
        }
        return best;
    }

    /** Chỉ chặt cây tự nhiên (có lá không phải do người đặt) để tránh phá nhà. */
    private boolean isNaturalTree(Minecraft mc, BlockPos log) {
        for (BlockPos pos : BlockPos.betweenClosed(log.offset(-2, 1, -2), log.offset(2, 8, 2))) {
            BlockState s = mc.level.getBlockState(pos);
            if (s.is(BlockTags.LEAVES) && s.hasProperty(BlockStateProperties.PERSISTENT)
                    && !s.getValue(BlockStateProperties.PERSISTENT)) return true;
        }
        return false;
    }
}
