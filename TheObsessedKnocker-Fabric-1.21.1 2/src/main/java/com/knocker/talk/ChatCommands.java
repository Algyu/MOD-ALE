package com.knocker.talk;

import com.google.gson.JsonElement;
import com.knocker.KnockerMod;
import com.knocker.entity.KnockerEntity;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/** Hablar con el Knocker por el chat (frases del menu + ordenes), y el comando .bond. */
public final class ChatCommands {
    private ChatCommands() {}

    private record Phrase(String norm, String category) {}

    private static List<Phrase> phrases;

    private static String norm(String s) {
        String n = Normalizer.normalize(s.toLowerCase(), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    private static List<Phrase> phrases() {
        if (phrases == null) {
            phrases = new ArrayList<>();
            for (JsonElement g : Dialogue.TALK.getAsJsonArray("TALK_GROUPS"))
                for (JsonElement it : g.getAsJsonObject().getAsJsonArray("items"))
                    phrases.add(new Phrase(norm(it.getAsJsonArray().get(0).getAsString()), it.getAsJsonArray().get(1).getAsString()));
        }
        return phrases;
    }

    private static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    private static final String[][] ORDERS = {
            {"sigueme", "follow_start"}, {"sigueme por favor", "follow_start"}, {"deja de seguirme", "follow_stop"},
            {"protegeme", "guard_on"}, {"deja de protegerme", "guard_off"}, {"ven", "come_to_me"}, {"ven aqui", "come_to_me"},
            {"espera", "wait"}, {"quedate", "wait"}, {"quieto", "wait"}, {"acuestate", "bed"}, {"a la cama", "bed"},
            {"baila", "dance"}, {"chocalas", "hand"}, {"choca esos cinco", "hand"}, {"acariciar", "pet"}, {"abrazar", "hug"},
            {"mina", "mine"}, {"minar", "mine"}, {"caza", "hunt"}, {"cazar", "hunt"}, {"cocina", "cook"}, {"cocinar", "cook"},
            {"cultiva", "farm"}, {"cultivar", "farm"}, {"ordena", "sort"}, {"ordenar", "sort"}, {"casa", "home_go"}, {"cancela", "task_stop"}};
    private static final String[] UNPORTED = {"ram", "construye", "construir", "algoritmo"};

    /** @return true si el mensaje debe ocultarse del chat. */
    public static boolean handleChat(ServerPlayer p, String raw) {
        String text = raw.trim();
        if (text.startsWith(".bond")) {
            String[] a = text.split("\\s+");
            if (a.length >= 2 && p.hasPermissions(2)) {
                try { Bond.set(p, Integer.parseInt(a[1])); } catch (NumberFormatException ignored) { }
            }
            int b = Bond.get(p);
            p.sendSystemMessage(Component.literal("§7[Vínculo] §f" + b + " §7/ " + Bond.MAX + " — " + Bond.label(Bond.tier(b), Dialogue.isMale(p))));
            return true;
        }
        KnockerEntity k = KnockerMod.findKnocker(p);
        if (k == null || k.distanceTo(p) > 64) return false;
        String n = norm(text);
        if (n.isEmpty()) return false;
        final String msg = text;
        p.getServer().execute(() -> respondTo(p, n, msg));
        return false;
    }

    private static void respondTo(ServerPlayer p, String n, String raw) {
        for (String[] o : ORDERS) {
            if (n.equals(o[0]) || (n.length() > 3 && lev(n, o[0]) <= 1)) { Talk.action(p, o[1]); return; }
        }
        for (String u : UNPORTED) {
            if (n.equals(u) || n.startsWith(u + " ")) {
                p.sendSystemMessage(Component.literal("§c[Port Java] Esa tarea aún no está portada desde la versión de Bedrock."));
                return;
            }
        }
        Phrase best = null;
        int bestScore = Integer.MAX_VALUE;
        for (Phrase ph : phrases()) {
            if (ph.norm().length() < 2) continue;
            int d = n.equals(ph.norm()) ? 0 : (ph.norm().length() >= 5 && lev(n, ph.norm()) <= 1 ? 1 : 99);
            if (d < bestScore) { bestScore = d; best = ph; }
        }
        if (best != null && bestScore <= 1) Talk.handleCategory(p, best.category());
    }

    public static void onJoin(ServerPlayer p) {
        if (p.getTags().contains("k_gender_chosen")) return;
        Component m = Component.literal("§8[ The Knocker ] §7¿Cómo prefieres que me dirija a ti?  ")
                .append(Component.literal("§9[Masculino]").setStyle(Style.EMPTY.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/knocker gender male"))))
                .append(Component.literal("  "))
                .append(Component.literal("§d[Femenino]").setStyle(Style.EMPTY.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/knocker gender female"))));
        p.sendSystemMessage(m);
    }

    public static void registerCommands(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("knocker").then(Commands.literal("gender")
                .then(Commands.literal("male").executes(c -> setGender(c.getSource(), true)))
                .then(Commands.literal("female").executes(c -> setGender(c.getSource(), false)))));
    }

    private static int setGender(CommandSourceStack s, boolean male) {
        ServerPlayer p = s.getPlayer();
        if (p == null) return 0;
        if (male) p.addTag("k_gender_male"); else p.removeTag("k_gender_male");
        p.addTag("k_gender_chosen");
        p.sendSystemMessage(Component.literal("§7Género guardado: " + (male ? "masculino" : "femenino")));
        return 1;
    }
}
