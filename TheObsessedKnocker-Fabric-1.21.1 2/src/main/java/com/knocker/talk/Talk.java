package com.knocker.talk;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.knocker.KnockerMod;
import com.knocker.entity.KnockerEntity;
import com.knocker.util.Scheduler;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** Port de handleCategory(), checkTaskBond() y acciones sociales del Susurro. */
public final class Talk {
    private static final Random RNG = new Random();

    private static final Map<String, Integer> GAIN = new HashMap<>();

    static {
        String[] one = {"whoAreYou", "areYouWatching", "notScared", "whyMe", "help", "areYouReal", "goodbye", "sorry", "dontGo",
                "silence", "iKnow", "findMe", "howLong", "whatDoYouWant", "doYouSleep", "areYouFollowing", "youreNotReal",
                "iCanHearYou", "stopWatching", "comeCloser", "iSeeYou", "beenThinking", "stayWithMe", "notYours", "youScareMe",
                "whatAreYou", "doneBefore", "caughtYou", "pathetic", "whereDay", "tellTrue", "wereYouHuman", "whatDidTheyDo",
                "whyChooseYou", "whatHappenedAfter", "hello", "thankYou", "yes", "proveIt", "needFood", "goingMining",
                "builtHouse", "findVillage", "findCave", "rememberLooks", "rememberName", "customOpt2", "customOpt3"};
        for (String s : one) GAIN.put(s, 1);
        for (String s : new String[] {"iLoveYou", "missedYou", "iMissYou"}) GAIN.put(s, 2);
        for (String s : new String[] {"goAway", "pleaseLeave", "no", "customOpt1"}) GAIN.put(s, 0);
    }

    private Talk() {}

    /** Respuesta a una frase del menu / del chat. */
    public static void handleCategory(ServerPlayer p, String category) {
        KnockerEntity near = KnockerMod.findKnocker(p);
        if (category.equals("askWhy") || category.equals("askWhyFor") || category.equals("askForWhat") || category.equals("askSoWhat")) {
            Dialogue.answerWhy(p, category, near != null && near.isWaiting());
            return;
        }
        Dialogue.recordAction(p, "cat_" + category);
        int tier = Bond.tier(p);
        int gain = GAIN.getOrDefault(category, 1);

        boolean custom = category.startsWith("customOpt");
        if (!category.equals("goAway") && !category.equals("pleaseLeave") && !category.equals("sorry") && !custom
                && p.getTags().contains("k_said_goaway")) {
            p.removeTag("k_said_goaway");
            JsonArray mem = Dialogue.TALK.getAsJsonObject("R").getAsJsonArray("rememberGoAway");
            Dialogue.sayPoolEntry(p, mem.get(RNG.nextInt(mem.size())), tier);
            if (gain > 0) Bond.add(p, gain);
            return;
        }
        if (!category.equals("iLoveYou") && !custom && p.getTags().contains("k_said_iloveyou")) {
            p.removeTag("k_said_iloveyou");
            if (RNG.nextDouble() < 0.40) {
                JsonArray mem = Dialogue.TALK.getAsJsonObject("R").getAsJsonArray("rememberILoveYou");
                Dialogue.sayPoolEntry(p, mem.get(RNG.nextInt(mem.size())), tier);
                if (gain > 0) Bond.add(p, gain);
                return;
            }
        }
        if (category.equals("goAway") || category.equals("pleaseLeave")) p.addTag("k_said_goaway");
        if (category.equals("iLoveYou")) p.addTag("k_said_iloveyou");

        if (category.equals("findMe") || category.equals("help")) {
            summonOrCall(p, category.equals("help"));
        }

        Dialogue.respond(p, category, tier, gain);

        if (category.equals("customOpt1")) {
            Bond.add(p, -5);
            if (tier == 0 && !p.getTags().contains("k_pacifist") && RNG.nextDouble() < 0.6) {
                KnockerEntity k = KnockerMod.findKnocker(p);
                if (k != null) k.evRush();
            }
        } else {
            boolean flatter = category.equals("iLoveYou") || category.equals("iMissYou") || category.equals("missedYou")
                    || category.equals("thankYou") || category.equals("stayWithMe") || category.equals("comeCloser")
                    || category.equals("beenThinking") || ((category.equals("customOpt2") || category.equals("customOpt3")) && tier >= 2);
            KnockerEntity k = KnockerMod.findKnocker(p);
            if (flatter && k != null) k.evShyCrouch();
        }
    }

    /** "Encuentrame" / "Ayuda": aparece o se teletransporta junto al jugador. */
    private static void summonOrCall(ServerPlayer p, boolean help) {
        int off = help ? 2 : 3;
        KnockerEntity k = KnockerMod.findAnyKnocker(p.getServer());
        if (k == null) {
            k = KnockerMod.KNOCKER.create(p.serverLevel());
            if (k == null) return;
            k.addTag("bypass");
            k.moveTo(p.getX() + off, p.getY(), p.getZ() + off, p.getYRot(), 0);
            p.serverLevel().addFreshEntity(k);
        } else {
            if (k.level() != p.level()) {
                k.changeDimension(new net.minecraft.world.level.portal.DimensionTransition(p.serverLevel(),
                        new net.minecraft.world.phys.Vec3(p.getX() + off, p.getY(), p.getZ() + off),
                        net.minecraft.world.phys.Vec3.ZERO, p.getYRot(), 0,
                        net.minecraft.world.level.portal.DimensionTransition.DO_NOTHING));
            } else {
                k.teleportTo(p.getX() + off, p.getY(), p.getZ() + off);
            }
            if (k.getMode() == KnockerEntity.Mode.LIE) k.standUp();
        }
        if (help) {
            final KnockerEntity kk = k;
            Scheduler.later(5, () -> {
                kk.evGuardianOn();
                Scheduler.later(400, () -> {
                    if (kk.isAlive()) kk.evGuardianOff();
                });
            });
        }
    }

    /** checkTaskBond(): ¿acepta una orden segun el vinculo? Devuelve false si se niega. */
    private static final Map<UUID, int[]> FATIGUE = new HashMap<>(); // [count, limit, tier, resetTick(int)]

    public static boolean checkTaskBond(ServerPlayer p, boolean speakAccept) {
        int tier = Bond.tier(p);
        boolean male = Dialogue.isMale(p);
        if (tier == 0) {
            String[] refusals = {"No.", "No quiero.", male ? "Hazlo tú mismo." : "Hazlo tú misma.",
                    "Claro, me pongo las pantuflas y voy corriendo, sí."};
            Dialogue.recordAction(p, "task_refused");
            Dialogue.say(p, refusals[RNG.nextInt(refusals.length)], tier, 0);
            return false;
        }
        if (tier >= 3) {
            if (speakAccept) Dialogue.say(p, new String[] {"Bien.", "Sin problema.", "Ya."}[RNG.nextInt(3)], tier, 0);
            return true;
        }
        int now = (int) Scheduler.now();
        int[] st = FATIGUE.get(p.getUUID());
        if (st == null || now >= st[3] || st[2] != tier) {
            int limit = tier == 1 ? (2 + (RNG.nextBoolean() ? 1 : 0)) : (6 + (RNG.nextBoolean() ? 1 : 0));
            st = new int[] {0, limit, tier, now + 6000};
            FATIGUE.put(p.getUUID(), st);
        }
        if (st[0] >= st[1]) {
            String[] refuses = tier == 1
                    ? new String[] {"Estoy cansado.", "No quiero.", "Más tarde."}
                    : new String[] {"Perdona, estoy cansado.", "No lo hagamos ahora, por favor.", "Más tarde.", "Disculpa, ahora no."};
            Dialogue.recordAction(p, "tired_refused");
            Dialogue.say(p, refuses[RNG.nextInt(refuses.length)], tier, 0);
            return false;
        }
        st[0]++;
        if (speakAccept) {
            String[] accepts = tier == 1
                    ? new String[] {"Está bien.", "Bueno, si hay que hacerlo.", "Solo una vez.", "Vale."}
                    : new String[] {"Bien.", "Sin problema.", "Ok.", "Ya."};
            Dialogue.say(p, accepts[RNG.nextInt(accepts.length)], tier, 0);
        }
        return true;
    }

    /** Acciones del menu "acciones" (follow, guard, wait, bed, dance, hand...). */
    public static void action(ServerPlayer p, String id) {
        KnockerEntity k = KnockerMod.findKnocker(p);
        int tier = Bond.tier(p);
        switch (id) {
            case "follow_start" -> {
                if (k == null) { Dialogue.say(p, "No estoy cerca de ti.", tier, 0); return; }
                if (!checkTaskBond(p, true)) return;
                Dialogue.recordAction(p, "follow_start");
                k.startFollow(p, false);
            }
            case "follow_stop" -> {
                if (k != null && k.isFollowing(p)) {
                    Dialogue.recordAction(p, "follow_stop");
                    k.stopFollow();
                    Dialogue.say(p, "Entendido, me quedo aquí.", tier, 0);
                } else if (k != null && k.isWaiting()) {
                    wait(p, k);
                }
            }
            case "guard_on" -> {
                if (k == null) return;
                if (!k.isFollowing(p) && !checkTaskBond(p, true)) return;
                Dialogue.recordAction(p, "guard_on");
                k.startFollow(p, true);
            }
            case "guard_off" -> {
                if (k != null && k.isGuarding()) {
                    Dialogue.recordAction(p, "guard_off");
                    k.startFollow(p, false);
                }
            }
            case "come_to_me" -> {
                if (k == null) { Dialogue.say(p, "Ahora no estoy cerca.", tier, 0); return; }
                Dialogue.recordAction(p, "come_to_me");
                k.comeTo(p);
                Dialogue.say(p, "Aquí estoy.", tier, 0);
            }
            case "wait" -> {
                if (k == null) return;
                wait(p, k);
            }
            case "bed" -> {
                if (k == null) return;
                if (!checkTaskBond(p, true)) return;
                Dialogue.recordAction(p, "bed_act");
                k.startRunToBed();
                Dialogue.respond(p, "lieOnBed", tier, tier >= 2 ? 1 : 0);
            }
            case "dance" -> {
                if (k == null) return;
                if (!checkTaskBond(p, true)) return;
                Dialogue.recordAction(p, "dance_act");
                k.startDance();
            }
            case "hand" -> {
                if (k == null) return;
                if (!checkTaskBond(p, true)) return;
                Dialogue.recordAction(p, "hand_act");
                k.doHandClap();
            }
            case "pet" -> {
                if (k == null) return;
                Dialogue.recordAction(p, "pet_act");
                Dialogue.respond(p, "petKnocker", tier, tier >= 1 ? 1 : 0);
            }
            case "hug" -> {
                if (k == null) return;
                Dialogue.recordAction(p, "hug_act");
                Dialogue.respond(p, "hugKnocker", tier, tier >= 1 ? 2 : 0);
            }
            case "mine", "hunt", "cook", "farm", "sort", "home_set", "home_go", "task_stop" -> com.knocker.task.Tasks.start(p, id);
            default -> {
            }
        }
    }

    private static void wait(ServerPlayer p, KnockerEntity k) {
        int tier = Bond.tier(p);
        if (k.isWaiting()) {
            Dialogue.recordAction(p, "unwait_act");
            k.endWait();
            Dialogue.say(p, "Ya no me quedo quieto.", tier, 0);
        } else {
            if (!checkTaskBond(p, false)) return;
            Dialogue.recordAction(p, "wait_act");
            k.startWait();
            Dialogue.respond(p, "waitKnocker", tier, 0);
        }
    }

    public static JsonElement dummy() {
        return null;
    }
}
