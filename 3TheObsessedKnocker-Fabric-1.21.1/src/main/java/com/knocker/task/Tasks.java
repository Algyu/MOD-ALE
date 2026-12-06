package com.knocker.task;

import com.knocker.KnockerMod;
import com.knocker.entity.KnockerEntity;
import com.knocker.menu.WhisperMenus;
import com.knocker.talk.Bond;
import com.knocker.talk.Dialogue;
import com.knocker.talk.Talk;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * Tareas del Knocker: mine, hunt, cook, farm, sort, home. Version simplificada del script de Bedrock:
 * mismas constantes (tabla de minerales, tiempos, recetas, cultivos), pero sin cutscenes ni el sistema de "algoritmos".
 * Solo una tarea activa por jugador.
 */
public final class Tasks {
    private Tasks() {}

    static final int MINE_AWAY_TICKS = 6000;
    static final int COOK_PERIOD = 100;
    static final int COOK_BATCH = 16;
    static final int FARM_MAX_TICKS = 24000;
    static final int FARM_KEEP = 8;
    static final Random R = new Random();

    // id, probabilidad, min, max (ORE_TABLE del addon)
    private static final Object[][] ORES = {
            {"minecraft:coal", 0.70, 10, 20}, {"minecraft:raw_iron", 0.50, 5, 15}, {"minecraft:lapis_lazuli", 0.50, 20, 30},
            {"minecraft:raw_gold", 0.30, 5, 10}, {"minecraft:emerald", 0.20, 1, 3}, {"minecraft:diamond", 0.10, 1, 2}};
    private static final Map<String, String> COOK = new LinkedHashMap<>();
    private static final Map<String, Integer> FUEL = Map.of("minecraft:coal", 8, "minecraft:charcoal", 8, "minecraft:coal_block", 80);

    static {
        COOK.put("minecraft:beef", "minecraft:cooked_beef"); COOK.put("minecraft:porkchop", "minecraft:cooked_porkchop");
        COOK.put("minecraft:mutton", "minecraft:cooked_mutton"); COOK.put("minecraft:chicken", "minecraft:cooked_chicken");
        COOK.put("minecraft:rabbit", "minecraft:cooked_rabbit"); COOK.put("minecraft:cod", "minecraft:cooked_cod");
        COOK.put("minecraft:salmon", "minecraft:cooked_salmon"); COOK.put("minecraft:potato", "minecraft:baked_potato");
        COOK.put("minecraft:kelp", "minecraft:dried_kelp");
    }

    private static final Set<String> MEATS = Set.of("minecraft:beef", "minecraft:porkchop", "minecraft:mutton", "minecraft:chicken", "minecraft:rabbit");

    private abstract static class Task {
        ServerPlayer player;
        KnockerEntity k;
        int ticks = 0;
        boolean done = false;

        abstract void tick(ServerLevel sl);

        void finish(String msg) {
            done = true;
            if (k.isAlive()) k.endTask();
            if (msg != null && player.isAlive()) Dialogue.say(player, msg, Bond.tier(player), 0);
        }
    }

    private static final Map<UUID, Task> ACTIVE = new HashMap<>();
    private static final Map<UUID, BlockPos> HOMES = new HashMap<>();

    public static void tick(MinecraftServer server) {
        Iterator<Map.Entry<UUID, Task>> it = ACTIVE.entrySet().iterator();
        while (it.hasNext()) {
            Task t = it.next().getValue();
            try {
                if (t.done || !t.k.isAlive() || t.player.hasDisconnected()) { it.remove(); continue; }
                t.ticks++;
                t.tick((ServerLevel) t.k.level());
                if (t.done) it.remove();
            } catch (Exception e) {
                e.printStackTrace();
                it.remove();
            }
        }
    }

    public static void stop(ServerPlayer p) {
        Task t = ACTIVE.remove(p.getUUID());
        if (t != null && t.k.isAlive()) {
            if (t instanceof Mine m) m.back(true); else t.finish(null);
        }
    }

    public static boolean busy(ServerPlayer p) {
        return ACTIVE.containsKey(p.getUUID());
    }

    /** Punto de entrada: id = mine, hunt, cook, farm, sort, home_set, home_go, task_stop. */
    public static void start(ServerPlayer p, String id) {
        int tier = Bond.tier(p);
        if (id.equals("task_stop")) { stop(p); return; }
        if (id.equals("home_set")) {
            HOMES.put(p.getUUID(), p.blockPosition());
            Dialogue.say(p, "Recordaré este lugar.", tier, 0);
            return;
        }
        KnockerEntity k = KnockerMod.findKnocker(p);
        if (k == null) { Dialogue.say(p, "No estoy cerca de ti.", tier, 0); return; }
        if (busy(p)) { Dialogue.say(p, "Ya estoy ocupado.", tier, 0); return; }
        if (!Talk.checkTaskBond(p, true)) return;
        Dialogue.recordAction(p, id + "_act");
        k.enterTask();
        Task t = switch (id) {
            case "mine" -> new Mine();
            case "hunt" -> new Hunt();
            case "cook" -> new Cook();
            case "farm" -> new Farm();
            case "sort" -> new Sort();
            case "home_go" -> new GoHome();
            default -> null;
        };
        if (t == null) { k.endTask(); return; }
        t.player = p;
        t.k = k;
        ACTIVE.put(p.getUUID(), t);
    }

    // ---------------------------------------------------------------- utilidades
    static void give(KnockerEntity k, ServerPlayer p, ItemStack s) {
        ItemStack left = k.inventory.addItem(s);
        if (!left.isEmpty() && p != null) p.drop(left, false);
    }

    static int count(KnockerEntity k, String id) {
        Item it = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
        int n = 0;
        for (int i = 0; i < k.inventory.getContainerSize(); i++) if (k.inventory.getItem(i).is(it)) n += k.inventory.getItem(i).getCount();
        return n;
    }

    static int take(KnockerEntity k, String id, int amount) {
        Item it = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
        int left = amount;
        for (int i = 0; i < k.inventory.getContainerSize() && left > 0; i++) {
            ItemStack s = k.inventory.getItem(i);
            if (s.is(it)) { int n = Math.min(left, s.getCount()); s.shrink(n); left -= n; }
        }
        return amount - left;
    }

    static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
    }

    static List<BlockPos> scan(ServerLevel sl, BlockPos c, int rx, int ry, java.util.function.Predicate<BlockState> f) {
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(c.offset(-rx, -ry, -rx), c.offset(rx, ry, rx))) {
            if (f.test(sl.getBlockState(p))) out.add(p.immutable());
        }
        out.sort(Comparator.comparingDouble(b -> b.distSqr(c)));
        return out;
    }

    static boolean walk(KnockerEntity k, BlockPos target, double speed) {
        k.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, speed);
        return k.distanceToSqr(target.getX() + 0.5, target.getY() + 0.5, target.getZ() + 0.5) <= 6.25;
    }

    // ---------------------------------------------------------------- MINAR
    private static class Mine extends Task {
        int phase = 0; // 0 corre lejos, 1 ausente
        Vec3 dir;
        int awayStart;

        @Override
        void tick(ServerLevel sl) {
            if (phase == 0) {
                if (ticks == 1) {
                    Vec3 d = k.position().subtract(player.position()).multiply(1, 0, 1);
                    dir = d.length() < 0.5 ? player.getLookAngle().multiply(1, 0, 1) : d;
                    dir = dir.normalize();
                }
                k.getNavigation().moveTo(k.getX() + dir.x * 10, k.getY(), k.getZ() + dir.z * 10, 2.4);
                if (k.distanceTo(player) >= 45 || ticks > 150) {
                    sl.sendParticles(net.minecraft.core.particles.ParticleTypes.SMOKE, k.getX(), k.getY() + 1, k.getZ(), 15, 0.3, 0.5, 0.3, 0.02);
                    k.setNoAi(true);
                    k.setInvisible(true);
                    k.setInvulnerable(true);
                    k.teleportTo(k.getX(), k.getY() + 0, k.getZ());
                    phase = 1;
                    awayStart = ticks;
                }
            } else if (ticks - awayStart >= MINE_AWAY_TICKS) {
                back(false);
            }
        }

        void back(boolean early) {
            double scale = early ? Math.min(1.0, (double) (ticks - awayStart) / MINE_AWAY_TICKS) : 1.0;
            ServerLevel sl = (ServerLevel) player.level();
            if (k.level() != sl) { finish(null); return; }
            Vec3 spot = null;
            for (int i = 0; i < 8 && spot == null; i++) {
                double a = R.nextDouble() * Math.PI * 2, r = 28 + R.nextDouble() * 6;
                int x = (int) Math.floor(player.getX() + Math.cos(a) * r), z = (int) Math.floor(player.getZ() + Math.sin(a) * r);
                int y = sl.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
                if (Math.abs(y - player.getY()) <= 4) spot = new Vec3(x + 0.5, y, z + 0.5);
            }
            if (spot == null) spot = player.position().add(2, 0, 2);
            k.teleportTo(spot.x, spot.y, spot.z);
            k.setNoAi(false);
            k.setInvisible(false);
            k.setInvulnerable(false);
            List<ItemStack> loot = new ArrayList<>();
            for (Object[] o : ORES) {
                if (R.nextDouble() >= (double) o[1]) continue;
                int amt = (int) Math.floor((((int) o[2]) + R.nextInt(((int) o[3]) - ((int) o[2]) + 1)) * scale);
                if (amt > 0) loot.add(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse((String) o[0])), amt));
            }
            for (ItemStack s : loot) give(k, player, s);
            int tier = Bond.tier(player);
            done = true;
            ACTIVE.remove(player.getUUID());
            k.endTask();
            if (loot.isEmpty()) { Dialogue.say(player, "No encontré nada.", tier, 0); return; }
            Dialogue.recordAction(player, "mine_done");
            Dialogue.say(player, "Toma, aquí tienes.", tier, 0);
            WhisperMenus.openInventoryOf(player, k);
        }
    }

    // ---------------------------------------------------------------- CAZAR
    private static class Hunt extends Task {
        int meatStart = -1;
        int target = 4;

        int meat() {
            int n = 0;
            for (String m : MEATS) n += count(k, m);
            return n;
        }

        @Override
        void tick(ServerLevel sl) {
            if (meatStart < 0) { meatStart = meat(); k.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE)); }
            // recoger carne del suelo
            if (ticks % 2 == 0) {
                for (ItemEntity ie : sl.getEntitiesOfClass(ItemEntity.class, k.getBoundingBox().inflate(7))) {
                    if (MEATS.contains(id(ie.getItem()))) { give(k, player, ie.getItem().copy()); ie.discard(); }
                }
            }
            if (meat() - meatStart >= target || ticks > 6000) {
                finish(meat() - meatStart > 0 ? "Hay carne. Está en mi bolsa." : "No encontré presas.");
                if (meat() - meatStart > 0) Dialogue.recordAction(player, "hunt_done");
                return;
            }
            if (k.getTarget() == null || !k.getTarget().isAlive()) {
                Animal best = null;
                for (Animal a : sl.getEntitiesOfClass(Animal.class, k.getBoundingBox().inflate(55))) {
                    String t = BuiltInRegistries.ENTITY_TYPE.getKey(a.getType()).toString();
                    if (!Set.of("minecraft:cow", "minecraft:pig", "minecraft:sheep", "minecraft:chicken", "minecraft:rabbit", "minecraft:mooshroom").contains(t)) continue;
                    if (best == null || a.distanceToSqr(k) < best.distanceToSqr(k)) best = a;
                }
                if (best != null) k.setTarget(best);
                else if (ticks > 400) { finish("No encontré presas."); return; }
            }
            if (k.getTarget() != null) k.getNavigation().moveTo(k.getTarget(), 1.6);
        }
    }

    // ---------------------------------------------------------------- COCINAR
    private static class Cook extends Task {
        BlockPos furnace;
        int last = 0;

        @Override
        void tick(ServerLevel sl) {
            if (furnace == null) {
                List<BlockPos> f = scan(sl, player.blockPosition(), 28, 12, s -> s.is(Blocks.FURNACE) || s.is(Blocks.SMOKER));
                if (f.isEmpty()) { finish("No veo un horno cerca."); return; }
                furnace = f.get(0);
            }
            if (!walk(k, furnace, 1.4)) { if (ticks > 1200) finish("No pude llegar al horno."); return; }
            k.getLookControl().setLookAt(furnace.getX() + 0.5, furnace.getY() + 0.5, furnace.getZ() + 0.5);
            if (ticks - last < COOK_PERIOD) return;
            last = ticks;
            int fuelItems = 0;
            for (var e : FUEL.entrySet()) fuelItems += count(k, e.getKey()) * e.getValue();
            boolean any = false;
            for (var e : COOK.entrySet()) {
                int have = count(k, e.getKey());
                if (have <= 0) continue;
                if (fuelItems <= 0) { finish("No hay combustible."); return; }
                int n = Math.min(Math.min(have, COOK_BATCH), fuelItems);
                take(k, e.getKey(), n);
                give(k, player, new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(e.getValue())), n));
                // consumir combustible
                int need = n;
                for (var f : FUEL.entrySet()) {
                    while (need > 0 && count(k, f.getKey()) > 0) { take(k, f.getKey(), 1); need -= f.getValue(); }
                }
                any = true;
                break;
            }
            if (!any) { Dialogue.recordAction(player, "cook_done"); finish(ticks < 300 ? "No hay comida cruda." : "Listo. Todo cocinado."); }
        }
    }

    // ---------------------------------------------------------------- CULTIVAR
    private static class Farm extends Task {
        @Override
        void tick(ServerLevel sl) {
            if (ticks > FARM_MAX_TICKS) { finish("Es suficiente por ahora."); return; }
            for (ItemEntity ie : sl.getEntitiesOfClass(ItemEntity.class, k.getBoundingBox().inflate(6))) {
                String i = id(ie.getItem());
                if (i.equals("minecraft:wheat") || i.equals("minecraft:carrot") || i.equals("minecraft:potato") || i.equals("minecraft:beetroot")
                        || i.endsWith("_seeds")) { give(k, player, ie.getItem().copy()); ie.discard(); }
            }
            if (ticks % 10 != 0) return;
            List<BlockPos> crops = scan(sl, player.blockPosition(), 16, 3, s -> s.getBlock() instanceof CropBlock c && c.isMaxAge(s));
            if (crops.isEmpty()) {
                if (ticks > 200) { Dialogue.recordAction(player, "farm_done"); finish("No hay nada más que cosechar."); }
                return;
            }
            BlockPos t = crops.get(0);
            if (walk(k, t, 1.4)) {
                BlockState s = sl.getBlockState(t);
                CropBlock cb = (CropBlock) s.getBlock();
                sl.destroyBlock(t, true, k);
                sl.setBlockAndUpdate(t, cb.getStateForAge(0)); // replantar
                k.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            }
        }
    }

    // ---------------------------------------------------------------- ORDENAR COFRES
    private static class Sort extends Task {
        @Override
        void tick(ServerLevel sl) {
            List<BlockPos> chests = scan(sl, k.blockPosition(), 16, 6, s -> s.getBlock() instanceof ChestBlock || s.getBlock() instanceof BarrelBlock);
            Set<Container> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            List<Container> cs = new ArrayList<>();
            for (BlockPos p : chests) {
                BlockState st = sl.getBlockState(p);
                Container c = st.getBlock() instanceof ChestBlock cb ? ChestBlock.getContainer(cb, st, sl, p, true)
                        : (sl.getBlockEntity(p) instanceof Container cc ? cc : null);
                if (c != null && seen.add(c)) cs.add(c);
            }
            if (cs.isEmpty()) { finish("No veo cofres cerca."); return; }
            List<ItemStack> all = new ArrayList<>();
            for (Container c : cs) for (int i = 0; i < c.getContainerSize(); i++) if (!c.getItem(i).isEmpty()) all.add(c.getItem(i).copy());
            // juntar iguales y ordenar por id
            List<ItemStack> merged = new ArrayList<>();
            for (ItemStack s : all) {
                boolean m = false;
                for (ItemStack o : merged) {
                    if (ItemStack.isSameItemSameComponents(o, s) && o.getCount() < o.getMaxStackSize()) {
                        int mv = Math.min(s.getCount(), o.getMaxStackSize() - o.getCount());
                        o.grow(mv); s.shrink(mv);
                        if (s.isEmpty()) { m = true; break; }
                    }
                }
                if (!m && !s.isEmpty()) merged.add(s);
            }
            merged.sort(Comparator.comparing(Tasks::id));
            for (Container c : cs) c.clearContent();
            int ci = 0, slot = 0;
            for (ItemStack s : merged) {
                while (ci < cs.size() && slot >= cs.get(ci).getContainerSize()) { ci++; slot = 0; }
                if (ci >= cs.size()) { give(k, player, s); continue; }
                cs.get(ci).setItem(slot++, s);
            }
            for (Container c : cs) c.setChanged();
            Dialogue.recordAction(player, "sort_done");
            finish("Ordenado.");
        }
    }

    // ---------------------------------------------------------------- IR A CASA
    private static class GoHome extends Task {
        @Override
        void tick(ServerLevel sl) {
            BlockPos h = HOMES.get(player.getUUID());
            if (h == null) { Dialogue.recordAction(player, "home_none"); finish("No tienes casa."); return; }
            if (walk(k, h, 1.5) || ticks > 1800) finish("Estoy en casa.");
        }
    }
}
