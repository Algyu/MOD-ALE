package com.knocker.talk;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.knocker.entity.KnockerEntity;
import com.knocker.util.Scheduler;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Todo el texto del mod vive en JSON (data/knocker/talk_data.json y entity_dialogue.json),
 * extraido literalmente del script y de la entidad del addon de Bedrock.
 */
public final class Dialogue {
    public static final String PREFIX = "§8[ The Knocker ]  ";
    private static final Random RNG = new Random();
    private static final Gson GSON = new Gson();

    public static JsonObject TALK;
    public static JsonObject ENT;

    private Dialogue() {}

    private static JsonObject load(String path) {
        try (InputStream in = Dialogue.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Falta " + path);
            return GSON.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void init() {
        TALK = load("/data/knocker/talk_data.json");
        ENT = load("/data/knocker/entity_dialogue.json");
    }

    // ------------------------------------------------------------------ utilidades
    public static <T> T pick(List<T> l) {
        return l.get(RNG.nextInt(l.size()));
    }

    public static List<String> strings(JsonArray a) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : a) out.add(e.getAsString());
        return out;
    }

    public static boolean isMale(ServerPlayer p) {
        return p != null && p.getTags().contains("k_gender_male");
    }

    public static String adaptGender(String text, boolean male) {
        if (!male || text == null) return text;
        String out = text;
        for (JsonElement el : TALK.getAsJsonArray("MALE_SPEECH_MAP")) {
            String fem = el.getAsJsonArray().get(0).getAsString();
            String masc = el.getAsJsonArray().get(1).getAsString();
            boolean anchored = fem.startsWith("^");
            String core = anchored ? fem.substring(1) : fem;
            String re = (anchored ? "^" : "(?<![\\p{L}])") + Pattern.quote(core) + "(?![\\p{L}])";
            Matcher m = Pattern.compile(re, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(out);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String found = m.group();
                String rep = Character.isUpperCase(found.charAt(0))
                        ? Character.toUpperCase(masc.charAt(0)) + masc.substring(1)
                        : masc;
                m.appendReplacement(sb, Matcher.quoteReplacement(rep));
            }
            m.appendTail(sb);
            out = sb.toString();
        }
        return out;
    }

    // ------------------------------------------------------------------ say / respond
    private static boolean inWhyReply = false;

    public static void say(ServerPlayer p, String message, int tier, int delay) {
        if (p == null || message == null) return;
        if (!inWhyReply) classifyForContext(p, message);
        String line = adaptGender(message.replace("{name}", p.getGameProfile().getName()), isMale(p));
        MinecraftServer server = p.getServer();
        if (server == null) return;
        Runnable send = () -> server.getPlayerList().broadcastSystemMessage(
                Component.literal(PREFIX + Bond.color(tier) + line), false);
        if (delay <= 0) Scheduler.later(0, send);
        else Scheduler.later(delay, send);
    }

    public static void sayDelayed(ServerPlayer p, String a, String b, int tier, int pause) {
        say(p, a, tier, 0);
        say(p, b, tier, pause <= 0 ? 45 : pause);
    }

    /** Un elemento del pool puede ser un string o un par [linea1, linea2]. */
    public static void sayPoolEntry(ServerPlayer p, JsonElement e, int tier) {
        if (e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            sayDelayed(p, a.get(0).getAsString(), a.get(1).getAsString(), tier, 45);
        } else {
            say(p, e.getAsString(), tier, 0);
        }
    }

    public static void respond(ServerPlayer p, String category, int tier, int gain) {
        JsonObject r = TALK.getAsJsonObject("R");
        if (!r.has(category)) return;
        JsonArray byTier = r.getAsJsonArray(category).get(tier).getAsJsonArray();
        JsonElement chosen = byTier.get(RNG.nextInt(byTier.size()));
        sayPoolEntry(p, chosen, tier);
        if (gain > 0) Bond.add(p, gain);
    }

    public static void threat(ServerPlayer p, int tier) {
        JsonArray pool = TALK.getAsJsonObject("T").getAsJsonArray("threats").get(tier).getAsJsonArray();
        say(p, pool.get(RNG.nextInt(pool.size())).getAsString(), tier, 0);
    }

    // ------------------------------------------------------------------ contexto de "por que?"
    private record Action(String kind, long tick) {}

    private static final Map<UUID, Action> LAST_ACTION = new HashMap<>();
    private static final Map<UUID, String> LAST_WHY = new HashMap<>();

    public static void recordAction(ServerPlayer p, String kind) {
        if (p == null) return;
        LAST_ACTION.put(p.getUUID(), new Action(kind, Scheduler.now()));
    }

    private static void classifyForContext(ServerPlayer p, String message) {
        String low = message.toLowerCase().trim();
        if (low.contains("no tienes casa") || low.contains("sin casa")) recordAction(p, "home_none");
        else if (low.contains("no toques mi hacha") || low.contains("manos fuera")) recordAction(p, "axe_touch");
        else if (low.contains("demasiado lejos")) recordAction(p, "too_far");
        else if (low.contains("ahora no está")) recordAction(p, "away");
        else if (low.contains("estoy cansado")) recordAction(p, "tired_refused");
        else if (low.equals("no.") || low.equals("no quiero.") || low.equals("ahora no.") || low.equals("más tarde.")
                || low.contains("hazlo tú mismo") || low.contains("hazlo tú misma") || low.contains("no quiero")
                || low.contains("me pongo las pantuflas")) recordAction(p, "task_refused");
        else if (low.contains("no hay horno") || low.contains("no hay comida") || low.contains("no hay carne")
                || low.contains("no hay combustible") || low.contains("no hay azada") || low.contains("no hay semillas")
                || low.contains("no hay pico") || low.contains("nada que cocinar") || low.contains("nada que asar"))
            recordAction(p, "missing_item");
    }

    private static String pickNoRepeat(UUID id, List<String> pool) {
        if (pool == null || pool.isEmpty()) return "...";
        String last = LAST_WHY.get(id);
        List<String> filtered = new ArrayList<>(pool);
        if (pool.size() > 1) filtered.remove(last);
        String chosen = pick(filtered.isEmpty() ? pool : filtered);
        LAST_WHY.put(id, chosen);
        return chosen;
    }

    /** askWhy / askWhyFor / askForWhat / askSoWhat */
    public static void answerWhy(ServerPlayer p, String key, boolean waitingFlag) {
        int tier = Bond.tier(p);
        Action rec = LAST_ACTION.get(p.getUUID());
        long now = Scheduler.now();
        long maxAge = (rec != null && rec.kind().equals("killed_player")) ? 400 : 1800;
        String active = (rec != null && now - rec.tick() <= maxAge) ? rec.kind() : null;
        if ("wait_act".equals(active) && !waitingFlag) active = "unwait_act";

        List<String> pool = null;
        if (key.equals("askForWhat")) {
            JsonObject m = TALK.getAsJsonObject("FOR_WHAT_MAP");
            if (active != null && m.has(active)) pool = strings(m.getAsJsonArray(active));
            else pool = List.of("Por todo lo bueno.", "Tú mismo sabes muy bien por qué.", "Por nada, simplemente salió así.");
        } else if (key.equals("askSoWhat")) {
            JsonObject m = TALK.getAsJsonObject("SO_WHAT_MAP");
            if (active != null && m.has(active)) pool = strings(m.getAsJsonArray(active));
            else pool = List.of("Por nada. Solo lo digo.", "Y lo otro: tenlo en cuenta.", "Decide tú qué hacer con eso.");
        } else {
            JsonObject m = TALK.getAsJsonObject("WHY_CONTEXT_MAP");
            if (active != null && m.has(active)) {
                JsonObject e = m.getAsJsonObject(active);
                JsonArray arr = (key.equals("askWhyFor") && e.has("whyFor")) ? e.getAsJsonArray("whyFor") : e.getAsJsonArray("why");
                pool = strings(arr);
            }
            if (pool == null || pool.isEmpty()) {
                pool = key.equals("askWhyFor")
                        ? List.of("Porque sí.", "Así tiene que ser.", "¿Y por qué preguntas?")
                        : List.of("Porque sí.", "No lo sé, así salió.", "¿Por qué lo preguntas?");
            }
        }
        inWhyReply = true;
        try {
            say(p, pickNoRepeat(p.getUUID(), pool), tier, 0);
        } finally {
            inWhyReply = false;
        }
    }

    // ------------------------------------------------------------------ dialogos de la entidad (/say)
    private static boolean tagsOk(JsonObject sel, java.util.Set<String> tags) {
        for (JsonElement t : sel.getAsJsonArray("tags")) if (!tags.contains(t.getAsString())) return false;
        for (JsonElement t : sel.getAsJsonArray("notTags")) if (tags.contains(t.getAsString())) return false;
        return true;
    }

    private static boolean scoresOk(JsonObject sel, Map<String, Integer> scores) {
        for (Map.Entry<String, JsonElement> e : sel.getAsJsonObject("scores").entrySet()) {
            Integer v = scores.get(e.getKey());
            if (v == null) return false;
            int lo = e.getValue().getAsJsonArray().get(0).getAsInt();
            int hi = e.getValue().getAsJsonArray().get(1).getAsInt();
            if (v < lo || v > hi) return false;
        }
        return true;
    }

    /**
     * Ejecuta los "say" de un evento de la entidad (execute as @s[...] at @s if entity @p[...] run say ...).
     * scores = puntuaciones aleatorias (praat, dash, lol, window...) ya sorteadas.
     */
    public static void entityLines(KnockerEntity k, String event, Map<String, Integer> scores) {
        JsonObject lines = ENT.getAsJsonObject("lines");
        if (!lines.has(event)) {
            return;
        }
        ServerPlayer near = k.nearestServerPlayer();
        for (JsonElement el : lines.getAsJsonArray(event)) {
            JsonObject l = el.getAsJsonObject();
            JsonObject self = l.getAsJsonObject("self");
            JsonObject pl = l.getAsJsonObject("player");
            if (!tagsOk(self, k.getTags()) || !scoresOk(self, scores)) continue;
            boolean playerSel = !pl.getAsJsonArray("tags").isEmpty() || !pl.getAsJsonArray("notTags").isEmpty()
                    || !pl.getAsJsonObject("scores").isEmpty();
            if (playerSel) {
                if (near == null || !tagsOk(pl, near.getTags())) continue;
                Map<String, Integer> pScores = new HashMap<>();
                pScores.put("bond", Bond.get(near));
                if (!scoresOk(pl, pScores)) continue;
            }
            String text = l.get("text").getAsString();
            MinecraftServer server = k.getServer();
            if (server != null) {
                server.getPlayerList().broadcastSystemMessage(Component.literal("[The Knocker] " + text), false);
            }
        }
    }
}
