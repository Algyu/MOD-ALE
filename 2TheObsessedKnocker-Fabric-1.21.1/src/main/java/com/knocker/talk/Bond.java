package com.knocker.talk;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ReadOnlyScoreInfo;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/**
 * Sistema de vinculo (bond). Igual que en Bedrock usa un objetivo de scoreboard
 * llamado "bond" (0..500) para que se pueda ver/editar con /scoreboard.
 * Tiers: 0 desconocido (0-99), 1 observado (100-249), 2 familiar (250-399), 3 obsesionado (400+).
 */
public final class Bond {
    public static final String OBJECTIVE = "bond";
    public static final int MAX = 500;

    private Bond() {}

    private static Objective objective(MinecraftServer server) {
        Scoreboard sb = server.getScoreboard();
        Objective o = sb.getObjective(OBJECTIVE);
        if (o == null) {
            o = sb.addObjective(OBJECTIVE, ObjectiveCriteria.DUMMY, Component.literal("bond"),
                    ObjectiveCriteria.RenderType.INTEGER, true, null);
        }
        return o;
    }

    public static int get(ServerPlayer p) {
        MinecraftServer server = p.getServer();
        if (server == null) return 0;
        Scoreboard sb = server.getScoreboard();
        Objective o = objective(server);
        ReadOnlyScoreInfo info = sb.getPlayerScoreInfo(p, o);
        return info == null ? 0 : info.value();
    }

    public static void set(ServerPlayer p, int value) {
        MinecraftServer server = p.getServer();
        if (server == null) return;
        int v = Math.max(0, Math.min(MAX, value));
        server.getScoreboard().getOrCreatePlayerScore(p, objective(server)).set(v);
    }

    public static void add(ServerPlayer p, int amount) {
        set(p, get(p) + amount);
    }

    public static int tier(int bond) {
        if (bond >= 400) return 3;
        if (bond >= 250) return 2;
        if (bond >= 100) return 1;
        return 0;
    }

    public static int tier(ServerPlayer p) {
        return tier(get(p));
    }

    public static String color(int tier) {
        return new String[] {"§7", "§6", "§d", "§4"}[Math.max(0, Math.min(3, tier))];
    }

    public static String label(int tier, boolean male) {
        if (male) {
            return new String[] {
                "Desconocido. Aún no te conoce.",
                "Observado. Te ha notado.",
                "Familiar. Siente algo por ti.",
                "Obsesionado. Nunca te dejará ir."
            }[tier];
        }
        return new String[] {
            "Desconocida. Todavía no te conoce.",
            "Observada. Te ha notado.",
            "Conocida. Siente algo por ti.",
            "Obsesionado. Nunca te dejará ir."
        }[tier];
    }

    public static String statusText(int bond, int tier) {
        if (bond <= 0) return "no te vio";
        if (tier == 0) return "te notó";
        if (tier == 1) return "te observa";
        if (tier == 2) return "te conoce";
        return "está obsesionado";
    }
}
