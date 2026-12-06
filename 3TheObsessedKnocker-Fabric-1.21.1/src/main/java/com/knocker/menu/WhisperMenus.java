package com.knocker.menu;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.knocker.KnockerMod;
import com.knocker.entity.KnockerEntity;
import com.knocker.talk.Bond;
import com.knocker.talk.Dialogue;
import com.knocker.talk.Talk;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Sustituye al "dock" de Bedrock (formularios con JSON UI) por un menu de cofre 9x6 del lado del servidor:
 * no necesita nada en el cliente. Pestanas: Frases, Acciones, Inventario, Vinculo, Ajustes.
 */
public final class WhisperMenus {
    private WhisperMenus() {}

    private static final String[][] ACTIONS = {
            {"follow_start", "Seguir", "minecraft:lead"},
            {"follow_stop", "Dejar de seguir", "minecraft:barrier"},
            {"guard_on", "Proteger", "minecraft:iron_sword"},
            {"guard_off", "No proteger", "minecraft:shield"},
            {"come_to_me", "Ven aquí", "minecraft:ender_pearl"},
            {"wait", "Esperar / dejar de esperar", "minecraft:clock"},
            {"bed", "Acostarse en la cama", "minecraft:red_bed"},
            {"dance", "Bailar", "minecraft:jukebox"},
            {"hand", "Chocar las manos", "minecraft:poppy"},
            {"pet", "Acariciar", "minecraft:wheat"},
            {"hug", "Abrazar", "minecraft:cake"},
            {"mine", "Tarea: minar", "minecraft:iron_pickaxe"},
            {"hunt", "Tarea: cazar comida", "minecraft:iron_axe"},
            {"cook", "Tarea: cocinar", "minecraft:furnace"},
            {"farm", "Tarea: cultivar", "minecraft:iron_hoe"},
            {"sort", "Tarea: ordenar cofres", "minecraft:barrel"},
            {"home_set", "Casa: marcar aquí", "minecraft:oak_door"},
            {"home_go", "Casa: ir a casa", "minecraft:white_bed"},
            {"task_stop", "Cancelar tarea", "minecraft:redstone_torch"},
    };

    private static ItemStack named(net.minecraft.world.item.Item item, String name, String... lore) {
        ItemStack s = new ItemStack(item);
        s.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal(name));
        if (lore.length > 0) {
            List<Component> l = new ArrayList<>();
            for (String x : lore) l.add(Component.literal(x));
            s.set(net.minecraft.core.component.DataComponents.LORE, new ItemLore(l));
        }
        return s;
    }

    private static net.minecraft.world.item.Item item(String id) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(id));
    }

    private static class KMenu extends ChestMenu {
        private final BiConsumer<Integer, ServerPlayer> onClick;

        KMenu(int id, Inventory inv, Container c, BiConsumer<Integer, ServerPlayer> onClick) {
            super(MenuType.GENERIC_9x6, id, inv, c, 6);
            this.onClick = onClick;
        }

        @Override
        public void clicked(int slot, int button, ClickType type, Player player) {
            if (slot >= 0 && player instanceof ServerPlayer sp && type != ClickType.QUICK_CRAFT) onClick.accept(slot, sp);
        }

        @Override
        public ItemStack quickMoveStack(Player p, int i) {
            return ItemStack.EMPTY;
        }
    }

    private static void open(ServerPlayer p, String title, SimpleContainer c, BiConsumer<Integer, ServerPlayer> onClick) {
        MenuProvider mp = new SimpleMenuProvider((id, inv, pl) -> new KMenu(id, inv, c, onClick), Component.literal(title));
        p.openMenu(mp);
    }

    private static void tabs(SimpleContainer c, String current) {
        String[][] t = {{"phrases", "Frases", "minecraft:writable_book"}, {"actions", "Acciones", "minecraft:iron_axe"},
                {"inventory", "Inventario del Knocker", "minecraft:chest"}, {"bond", "Vínculo", "minecraft:ender_eye"},
                {"settings", "Ajustes", "minecraft:comparator"}};
        for (int i = 0; i < t.length; i++) {
            ItemStack s = named(item(t[i][2]), (t[i][0].equals(current) ? "§a▶ " : "§f") + t[i][1]);
            c.setItem(i, s);
        }
        for (int i = 5; i < 9; i++) c.setItem(i, named(Items.GRAY_STAINED_GLASS_PANE, " "));
    }

    private static boolean tabClick(int slot, ServerPlayer p) {
        String[] ids = {"phrases", "actions", "inventory", "bond", "settings"};
        if (slot >= 0 && slot < ids.length) {
            openMain(p, ids[slot], 0);
            return true;
        }
        return false;
    }

    public static void openMain(ServerPlayer p, String tab, int page) {
        SimpleContainer c = new SimpleContainer(54);
        tabs(c, tab);
        int tier = Bond.tier(p);
        switch (tab) {
            case "phrases" -> {
                List<String[]> flat = new ArrayList<>();
                for (JsonElement g : Dialogue.TALK.getAsJsonArray("TALK_GROUPS")) {
                    String title = g.getAsJsonObject().get("title").getAsString();
                    for (JsonElement it : g.getAsJsonObject().getAsJsonArray("items")) {
                        JsonArray a = it.getAsJsonArray();
                        flat.add(new String[] {a.get(0).getAsString(), a.get(1).getAsString(), title});
                    }
                }
                int per = 36;
                int pages = Math.max(1, (flat.size() + per - 1) / per);
                int pg = Math.max(0, Math.min(page, pages - 1));
                for (int i = 0; i < per; i++) {
                    int idx = pg * per + i;
                    if (idx >= flat.size()) break;
                    c.setItem(9 + i, named(Items.PAPER, "§f" + flat.get(idx)[0], "§7" + flat.get(idx)[2]));
                }
                if (pg > 0) c.setItem(45, named(Items.ARROW, "« Anterior"));
                c.setItem(49, named(Items.BOOK, "Página " + (pg + 1) + "/" + pages));
                if (pg < pages - 1) c.setItem(53, named(Items.ARROW, "Siguiente »"));
                open(p, "El Susurro - Frases", c, (slot, pl) -> {
                    if (tabClick(slot, pl)) return;
                    if (slot == 45 && pg > 0) { openMain(pl, "phrases", pg - 1); return; }
                    if (slot == 53 && pg < pages - 1) { openMain(pl, "phrases", pg + 1); return; }
                    if (slot >= 9 && slot < 45) {
                        int idx = pg * per + (slot - 9);
                        if (idx < flat.size()) {
                            pl.closeContainer();
                            Dialogue.say(pl, "§f" + flat.get(idx)[0], 0, 0); // eco de lo que dijo el jugador
                            Talk.handleCategory(pl, flat.get(idx)[1]);
                        }
                    }
                });
            }
            case "actions" -> {
                for (int i = 0; i < ACTIONS.length; i++) c.setItem(9 + i, named(item(ACTIONS[i][2]), "§f" + ACTIONS[i][1]));
                open(p, "El Susurro - Acciones", c, (slot, pl) -> {
                    if (tabClick(slot, pl)) return;
                    if (slot >= 9 && slot < 9 + ACTIONS.length) {
                        pl.closeContainer();
                        Talk.action(pl, ACTIONS[slot - 9][0]);
                    }
                });
            }
            case "bond" -> {
                int b = Bond.get(p);
                c.setItem(22, named(Items.ENDER_EYE, Bond.color(tier) + "Vínculo: " + b + " / " + Bond.MAX,
                        Bond.label(tier, Dialogue.isMale(p)), "El Knocker " + Bond.statusText(b, tier) + "."));
                open(p, "El Susurro - Vínculo", c, (slot, pl) -> tabClick(slot, pl));
            }
            case "settings" -> {
                boolean male = Dialogue.isMale(p);
                boolean pac = p.getTags().contains("k_pacifist_on");
                c.setItem(20, named(Items.BLUE_DYE, (male ? "§a▶ " : "§f") + "Género: masculino"));
                c.setItem(21, named(Items.PINK_DYE, (!male ? "§a▶ " : "§f") + "Género: femenino"));
                c.setItem(24, named(pac ? Items.LIME_DYE : Items.RED_DYE, "Modo pacífico: " + (pac ? "§aACTIVADO" : "§cdesactivado"),
                        "§7Si está activo, el Knocker no te atacará."));
                open(p, "El Susurro - Ajustes", c, (slot, pl) -> {
                    if (tabClick(slot, pl)) return;
                    if (slot == 20) { pl.addTag("k_gender_male"); openMain(pl, "settings", 0); }
                    else if (slot == 21) { pl.removeTag("k_gender_male"); openMain(pl, "settings", 0); }
                    else if (slot == 24) {
                        if (pl.getTags().contains("k_pacifist_on")) pl.removeTag("k_pacifist_on"); else pl.addTag("k_pacifist_on");
                        KnockerEntity k = KnockerMod.findKnocker(pl);
                        if (k != null) {
                            if (pl.getTags().contains("k_pacifist_on")) k.addTag("k_pacifist_on"); else k.removeTag("k_pacifist_on");
                        }
                        openMain(pl, "settings", 0);
                    }
                });
            }
            case "inventory" -> {
                KnockerEntity k = KnockerMod.findKnocker(p);
                if (k == null) {
                    Dialogue.say(p, "No estoy cerca de ti.", tier, 0);
                    return;
                }
                openInventoryOf(p, k);
            }
            default -> {
            }
        }
    }

    /** Muestra la bolsa del Knocker. Clic en un objeto = tomarlo; clic en tu inventario = dejarle el objeto. */
    public static void openInventoryOf(ServerPlayer p, KnockerEntity k) {
        if (Bond.tier(p) < 2 && !p.getTags().contains("k_inv_any")) {
            Dialogue.say(p, "No toques mis cosas.", Bond.tier(p), 0);
            return;
        }
        SimpleContainer c = new SimpleContainer(54);
        tabs(c, "inventory");
        for (int i = 0; i < 36; i++) c.setItem(9 + i, k.inventory.getItem(i).copy());
        open(p, "El Susurro - Inventario", c, (slot, pl) -> {
            if (tabClick(slot, pl)) return;
            if (slot >= 9 && slot < 45) {
                ItemStack s = k.inventory.getItem(slot - 9);
                if (!s.isEmpty()) {
                    ItemStack take = s.copy();
                    k.inventory.setItem(slot - 9, ItemStack.EMPTY);
                    if (!pl.getInventory().add(take)) pl.drop(take, false);
                    openInventoryOf(pl, k);
                }
            } else if (slot >= 54) {
                var slotObj = pl.containerMenu.slots.get(slot);
                ItemStack s = slotObj.getItem();
                if (!s.isEmpty()) {
                    ItemStack rest = k.inventory.addItem(s.copy());
                    slotObj.set(rest);
                    openInventoryOf(pl, k);
                }
            }
        });
    }
}
