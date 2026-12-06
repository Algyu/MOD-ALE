package com.knocker;

import com.knocker.entity.KnockerEntity;
import com.knocker.item.WhisperItem;
import com.knocker.talk.ChatCommands;
import com.knocker.talk.Dialogue;
import com.knocker.util.Scheduler;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.Heightmap;

import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class KnockerMod implements ModInitializer {
    public static final String ID = "knocker";
    /** Igual que FIRST_APPEARANCE_TICKS del addon: no aparece de forma natural antes de 2 dias. */
    public static final long FIRST_APPEARANCE_TICKS = 48000L;

    public static final Map<String, SoundEvent> SOUNDS = new HashMap<>();
    public static EntityType<KnockerEntity> KNOCKER;
    public static Item WHISPER;
    public static Item SPAWN_EGG;

    public static ResourceLocation id(String p) {
        return ResourceLocation.fromNamespaceAndPath(ID, p);
    }

    @Override
    public void onInitialize() {
        Dialogue.init();
        for (String n : new String[] {"mob.knocker.axe_fatal", "mob.knocker.axe_hit", "mob.knocker.bed_claps", "mob.knocker.breath",
                "mob.knocker.choke_drone", "mob.knocker.dance_music", "mob.knocker.death", "mob.knocker.ear_ring",
                "mob.knocker.hand_clap", "mob.knocker.hit", "mob.knocker.idle", "mob.knocker.ram_hit", "mob.knocker.scare",
                "mob.knocker.spawn", "mob.knocker.whistle", "mob.sounddoor.say", "mob.soundwindow.say"}) {
            ResourceLocation rl = id(n);
            SOUNDS.put(n, net.minecraft.core.Registry.register(BuiltInRegistries.SOUND_EVENT, rl, SoundEvent.createVariableRangeEvent(rl)));
        }

        KNOCKER = net.minecraft.core.Registry.register(BuiltInRegistries.ENTITY_TYPE, id("knocker"),
                EntityType.Builder.of(KnockerEntity::new, MobCategory.MONSTER).sized(0.5F, 1.65F).fireImmune()
                        .clientTrackingRange(10).build("knocker"));
        FabricDefaultAttributeRegistry.register(KNOCKER, KnockerEntity.createAttributes());

        WHISPER = net.minecraft.core.Registry.register(BuiltInRegistries.ITEM, id("whisper"), new WhisperItem(new Item.Properties().stacksTo(1)));
        SPAWN_EGG = net.minecraft.core.Registry.register(BuiltInRegistries.ITEM, id("knocker_spawn_egg"),
                new SpawnEggItem(KNOCKER, 0x1A1A1A, 0xB0B0B0, new Item.Properties()));
        net.minecraft.core.Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, id("main"), FabricItemGroup.builder()
                .title(Component.translatable("itemGroup.knocker"))
                .icon(() -> new ItemStack(WHISPER))
                .displayItems((params, out) -> { out.accept(WHISPER); out.accept(SPAWN_EGG); })
                .build());

        SpawnPlacements.register(KNOCKER, SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, KnockerMod::checkSpawn);
        // peso 30 oscuro / 5 con luz del addon -> 35, filtrado por luz en checkSpawn
        BiomeModifications.addSpawn(BiomeSelectors.foundInOverworld(), MobCategory.MONSTER, KNOCKER, 35, 1, 1);

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Scheduler.tick();
            com.knocker.task.Tasks.tick(server);
            if (server.getTickCount() % 40 == 0) enforceSingle(server);
            if (server.getTickCount() % 200 == 0) {
                for (ServerPlayer p : server.getPlayerList().getPlayers()) giveWhisper(p);
            }
        });
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((h, s, server) -> {
            giveWhisper(h.getPlayer());
            ChatCommands.onJoin(h.getPlayer());
        });
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((msg, sender, params) -> !ChatCommands.handleChat(sender, msg.signedContent()));
        CommandRegistrationCallback.EVENT.register((d, c, e) -> ChatCommands.registerCommands(d));
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, be) -> !(player.getMainHandItem().getItem() instanceof WhisperItem));
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof ItemEntity ie && ie.getItem().getItem() instanceof WhisperItem) ie.discard();
        });
    }

    public static void giveWhisper(ServerPlayer p) {
        if (p.isSpectator()) return;
        for (ItemStack s : p.getInventory().items) if (s.getItem() instanceof WhisperItem) return;
        if (p.getInventory().offhand.get(0).getItem() instanceof WhisperItem) return;
        p.getInventory().add(new ItemStack(WHISPER));
    }

    /** Solo debe existir un Knocker (los generados con huevo/comando llevan el tag "bypass"). */
    private static void enforceSingle(MinecraftServer server) {
        KnockerEntity first = null;
        for (ServerLevel l : server.getAllLevels()) {
            List<? extends KnockerEntity> ks = l.getEntities(KNOCKER, e -> true);
            for (KnockerEntity k : ks) {
                if (k.getTags().contains("bypass")) continue;
                if (first == null) first = k; else k.discard();
            }
        }
    }

    public static boolean checkSpawn(EntityType<KnockerEntity> t, ServerLevelAccessor lvl, MobSpawnType type, BlockPos pos, RandomSource r) {
        if (type == MobSpawnType.NATURAL) {
            ServerLevel sl = lvl.getLevel();
            if (sl.getGameTime() < FIRST_APPEARANCE_TICKS) return false;
            if (findAnyKnocker(sl.getServer()) != null) return false;
            if (lvl.getMaxLocalRawBrightness(pos) > 7 && r.nextInt(7) != 0) return false;
            var p = sl.getNearestPlayer(pos.getX(), pos.getY(), pos.getZ(), 64, false);
            if (p == null || p.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) < 24 * 24) return false;
        }
        return net.minecraft.world.entity.Mob.checkMobSpawnRules(t, lvl, type, pos, r);
    }

    public static KnockerEntity findAnyKnocker(MinecraftServer server) {
        for (ServerLevel l : server.getAllLevels()) {
            List<? extends KnockerEntity> ks = l.getEntities(KNOCKER, e -> true);
            if (!ks.isEmpty()) return ks.get(0);
        }
        return null;
    }

    /** Knocker mas cercano (misma dimension, hasta 256 bloques). */
    public static KnockerEntity findKnocker(ServerPlayer p) {
        List<? extends KnockerEntity> ks = p.serverLevel().getEntities(KNOCKER, e -> e.distanceToSqr(p) < 256.0 * 256.0);
        KnockerEntity best = null;
        for (KnockerEntity k : ks) if (best == null || k.distanceToSqr(p) < best.distanceToSqr(p)) best = k;
        return best;
    }
}
