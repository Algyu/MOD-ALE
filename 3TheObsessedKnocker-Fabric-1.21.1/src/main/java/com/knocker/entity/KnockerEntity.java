package com.knocker.entity;

import com.knocker.KnockerMod;
import com.knocker.talk.Bond;
import com.knocker.talk.Dialogue;
import com.knocker.util.Scheduler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.BooleanSupplier;

/**
 * Port de scary:knocker. Los "component groups" de Bedrock se traducen a {@link Mode}
 * y los eventos de la entidad (leave, pathx, rush, thief...) a metodos ev*().
 * Se conservan los nombres de tags de Bedrock (b_stranger, pop, dag, boef, chat1...).
 */
public class KnockerEntity extends PathfinderMob {
    // ------------------------------------------------------------------ constantes
    /** Los objetos robados se pierden cuando el Knocker se despide (como el cofre trampa oculto de Bedrock). */
    public static final boolean LOSE_STOLEN_ITEMS_ON_DESPAWN = true;
    public static final int LEAVE_INTERVAL = 28 * 20;

    private static final Random R = new Random();

    public enum Mode {
        STALKER, PLAY, THIEF, PYRO, FACE, PSY, RUSH, BED, SLEEP, LOOT,
        FOLLOW, GUARDIAN, GUARD, WAIT, RUN_TO_BED, LIE, DANCE, TASK
    }

    // ------------------------------------------------------------------ datos sincronizados
    private static final EntityDataAccessor<Integer> VARIANT = SynchedEntityData.defineId(KnockerEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> LIE_POSE = SynchedEntityData.defineId(KnockerEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> SNEAKING = SynchedEntityData.defineId(KnockerEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> RAISED = SynchedEntityData.defineId(KnockerEntity.class, EntityDataSerializers.BOOLEAN);

    // ------------------------------------------------------------------ estado
    private Mode mode = Mode.STALKER;
    private int modeTicks = 0;
    private int tickx = 0;            // contador "tickx" de Bedrock (despawn a 1111 ticks de furia acumulada)
    private int haastx = 0;           // ticks sin ser mirado (pathx a 3000)
    private int hitcd = 0;
    private int attackCd = 0;
    private Integer giftcd = null;    // puede no existir, igual que el score de Bedrock
    private int sneakTicks = 0;
    private int stayTicks = 0;
    private BlockPos goal = null;
    private boolean climbing = false;
    private int guideCooldown = 0;
    private java.util.UUID followUuid = null;
    private boolean followSprint = false;
    private int danceTicks = 0;
    private boolean ziener = true;
    public final SimpleContainer inventory = new SimpleContainer(36);

    public KnockerEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.xpReward = 0;
        if (getNavigation() instanceof GroundPathNavigation nav) {
            nav.setCanOpenDoors(true);
            nav.setCanFloat(true);
        }
        this.setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 200.0)
                .add(Attributes.MOVEMENT_SPEED, 0.24)
                .add(Attributes.FOLLOW_RANGE, 48.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
                .add(Attributes.ATTACK_DAMAGE, 9.0)
                .add(Attributes.STEP_HEIGHT, 1.0);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(VARIANT, 0);
        builder.define(LIE_POSE, 0);
        builder.define(SNEAKING, false);
        builder.define(RAISED, false);
    }

    // ------------------------------------------------------------------ goals
    /** MeleeAttackGoal que solo funciona en ciertos modos y con alcance ampliado (reach_multiplier 2.5). */
    private static class GatedMelee extends MeleeAttackGoal {
        private final BooleanSupplier gate;
        private final double reach;

        GatedMelee(PathfinderMob m, double speed, double reach, BooleanSupplier gate) {
            super(m, speed, true);
            this.gate = gate;
            this.reach = reach;
        }

        @Override
        public boolean canUse() {
            return gate.getAsBoolean() && super.canUse();
        }

        @Override
        public boolean canContinueToUse() {
            return gate.getAsBoolean() && super.canContinueToUse();
        }

    }

    /** random_stroll solo en los modos que lo tienen en Bedrock (stalker, speels, loot). */
    private static class ModalStroll extends RandomStrollGoal {
        private final KnockerEntity k;

        ModalStroll(KnockerEntity k, double speed) {
            super(k, speed);
            this.k = k;
        }

        @Override
        public boolean canUse() {
            return (k.mode == Mode.STALKER || k.mode == Mode.PLAY || k.mode == Mode.LOOT) && super.canUse();
        }
    }

    /** move_to_block: cofres (ladron), troncos/hojas/cesped (piro) y camas (modo dia). */
    private static class MoveToTargetBlockGoal extends net.minecraft.world.entity.ai.goal.Goal {
        private final KnockerEntity k;

        MoveToTargetBlockGoal(KnockerEntity k) {
            this.k = k;
            setFlags(EnumSet.of(Flag.MOVE));
        }

        @Override
        public boolean canUse() {
            return k.goal != null && (k.mode == Mode.THIEF || k.mode == Mode.PYRO || k.mode == Mode.FACE
                    || k.mode == Mode.BED || k.mode == Mode.RUN_TO_BED) && k.getTarget() == null;
        }

        @Override
        public boolean canContinueToUse() {
            return canUse();
        }

        @Override
        public void tick() {
            if (k.goal == null) return;
            double speed = switch (k.mode) {
                case BED -> 2.22;
                case THIEF -> 1.11;
                case RUN_TO_BED -> 1.35;
                default -> 1.0;
            };
            if (k.getNavigation().isDone() || k.tickCount % 20 == 0) {
                k.getNavigation().moveTo(k.goal.getX() + 0.5, k.goal.getY(), k.goal.getZ() + 0.5, speed);
            }
        }
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new GatedMelee(this, 2.0, 2.5, () -> mode == Mode.RUSH || mode == Mode.PSY));
        goalSelector.addGoal(1, new GatedMelee(this, 1.35, 1.0, () -> mode == Mode.GUARDIAN || mode == Mode.GUARD));
        goalSelector.addGoal(2, new OpenDoorGoal(this, false));
        goalSelector.addGoal(3, new MoveToTargetBlockGoal(this));
        goalSelector.addGoal(4, new ModalStroll(this, 1.0));
        goalSelector.addGoal(9, new LookAtPlayerGoal(this, Player.class, 75.0F, 0.006F));
    }

    // ------------------------------------------------------------------ getters
    public Mode getMode() {
        return mode;
    }

    public int getVariant() {
        return entityData.get(VARIANT);
    }

    private void setVariant(int v) {
        entityData.set(VARIANT, v);
    }

    public int getLiePose() {
        return entityData.get(LIE_POSE);
    }

    public boolean isKnockerSneaking() {
        return entityData.get(SNEAKING);
    }

    public boolean armsRaised() {
        return entityData.get(RAISED);
    }

    public boolean silenced() {
        return getTags().contains("shut");
    }

    public ServerPlayer nearestServerPlayer() {
        Player p = level().getNearestPlayer(this, 256);
        return p instanceof ServerPlayer sp ? sp : null;
    }

    private boolean has(String tag) {
        return getTags().contains(tag);
    }

    private static int r(int lo, int hi) {
        return lo + R.nextInt(hi - lo + 1);
    }

    @Override
    public boolean removeWhenFarAway(double d) {
        return false;
    }

    // ------------------------------------------------------------------ inmunidades
    @Override
    public boolean isInvulnerableTo(DamageSource s) {
        if (super.isInvulnerableTo(s)) return true;
        return s.is(DamageTypeTags.IS_FALL) || s.is(DamageTypeTags.IS_EXPLOSION) || s.is(DamageTypeTags.IS_PROJECTILE)
                || s.is(DamageTypeTags.IS_FIRE) || s.is(DamageTypes.LAVA) || s.is(DamageTypeTags.IS_DROWNING)
                || s.is(DamageTypes.IN_WALL) || s.is(DamageTypes.MAGIC) || s.is(DamageTypes.WITHER)
                || s.is(DamageTypeTags.IS_LIGHTNING) || s.is(DamageTypes.THORNS)
                || (s.is(DamageTypes.FELL_OUT_OF_WORLD) && !s.is(DamageTypes.GENERIC_KILL));
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean ok = super.hurt(source, amount);
        if (ok && !level().isClientSide && source.getEntity() instanceof ServerPlayer p) {
            evHit(p);
        }
        return ok;
    }

    // ------------------------------------------------------------------ sonidos
    private static SoundEvent snd(String name) {
        return KnockerMod.SOUNDS.get(name);
    }

    private void play(String name, float vol, float pitch) {
        SoundEvent s = snd(name);
        if (s != null) level().playSound(null, getX(), getY(), getZ(), s, SoundSource.HOSTILE, vol, pitch);
    }

    @Override
    protected SoundEvent getAmbientSound() {
        return has("pappa") || isInvisible() ? null : snd("mob.knocker.breath");
    }

    @Override
    public int getAmbientSoundInterval() {
        return 560;
    }

    @Override
    protected SoundEvent getHurtSound(DamageSource s) {
        return snd("mob.knocker.hit");
    }

    @Override
    protected SoundEvent getDeathSound() {
        return snd("mob.knocker.death");
    }

    @Override
    protected float getSoundVolume() {
        return 3.0F;
    }

    // ------------------------------------------------------------------ spawn
    @Override
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance diff, MobSpawnType reason, SpawnGroupData data) {
        SpawnGroupData d = super.finalizeSpawn(level, diff, reason, data);
        if (reason != MobSpawnType.NATURAL && reason != MobSpawnType.CHUNK_GENERATION) {
            addTag("bypass");
        } else {
            play("mob.knocker.spawn", 4.0F, 1.0F);
        }
        return d;
    }

    // ------------------------------------------------------------------ interaccion
    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (!level().isClientSide && player instanceof ServerPlayer sp && hand == InteractionHand.MAIN_HAND) {
            com.knocker.menu.WhisperMenus.openInventoryOf(sp, this);
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    // ------------------------------------------------------------------ bucle del servidor
    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (!(level() instanceof ServerLevel sl)) return;
        modeTicks++;

        // rescate si cae al vacio (el vacio no le hace dano en Bedrock)
        if (getY() < sl.getMinBuildHeight() - 10) {
            ServerPlayer p = nearestServerPlayer();
            if (p != null) teleportTo(p.getX(), p.getY() + 1, p.getZ());
        }

        // sacar al Knocker de bloques solidos (corrector de "estar atascado")
        if (tickCount % 10 == 0) unstick(sl);

        // sensor de entorno (dia/noche)
        boolean day = sl.isDay();
        if (day && !has("dag") && !has("psy") && !has("pyro") && !has("focus")
                && mode != Mode.FOLLOW && mode != Mode.GUARDIAN && mode != Mode.GUARD && mode != Mode.WAIT
                && mode != Mode.RUN_TO_BED && mode != Mode.LIE && mode != Mode.DANCE && mode != Mode.TASK) {
            evDag();
        } else if (!day && has("dag")) {
            removeTag("dag");
        }

        // escalada (klim) / caminar (voet), tick 13 / 38 de Bedrock
        if (tickCount % 111 == 13) climbing = sl.getNearestPlayer(this, 128) != null;
        if (tickCount % 111 == 38) {
            Player near = sl.getNearestPlayer(this, 2);
            if (near != null) climbing = false;
        }

        // limpiar camino de tierra (grass_path -> dirt)
        BlockPos under = blockPosition().below();
        if (sl.getBlockState(under).is(Blocks.DIRT_PATH)) sl.setBlockAndUpdate(under, Blocks.DIRT.defaultBlockState());

        // puertas y ventanas
        if (tickCount % 6 == 0) updateDoorWindowTags(sl);
        if (mode == Mode.STALKER && tickCount % 140 == 0) {
            if (has("k_closed_door") && R.nextInt(3) == 0) evDoor();
            else if (has("k_outside_window") && R.nextInt(3) == 0) evWindow();
        }

        // "ziener": relocalizarse si nadie lo mira en 3000 ticks
        if (ziener && (mode == Mode.STALKER || mode == Mode.PLAY || mode == Mode.SLEEP || mode == Mode.LOOT)) {
            if (!has("pop") && isLookedAt()) haastx = 0;
            else if (++haastx >= 3000) {
                haastx = 0;
                if (mode == Mode.SLEEP) removeAllEffectsKeepInvisible();
                evPathx();
            }
        }

        if (sneakTicks > 0 && --sneakTicks == 0) setSneaking(false);

        // reach_multiplier 2.5 de Bedrock: ataca desde mas lejos que el cuerpo a cuerpo normal
        if (attackCd > 0) attackCd--;
        LivingEntity tgt = getTarget();
        if (tgt != null && tgt.isAlive() && attackCd <= 0
                && (mode == Mode.RUSH || mode == Mode.PSY) && distanceTo(tgt) <= 3.0F && hasLineOfSight(tgt)) {
            swing(InteractionHand.MAIN_HAND);
            doHurtTarget(tgt);
            attackCd = 20;
        }

        switch (mode) {
            case STALKER -> {
                if (modeTicks >= LEAVE_INTERVAL) evLeave();
            }
            case PLAY -> {
            }
            case THIEF -> tickThief(sl);
            case PYRO, FACE -> tickPyro(sl);
            case PSY, RUSH -> tickAngry(sl);
            case BED -> tickBed(sl);
            case SLEEP -> {
            }
            case FOLLOW, GUARD -> tickFollow(sl);
            case GUARDIAN -> tickGuardian(sl);
            case DANCE -> tickDance(sl);
            case RUN_TO_BED -> tickRunToBed(sl);
            default -> {
            }
        }
    }

    private void unstick(ServerLevel sl) {
        BlockPos p = blockPosition();
        BlockState s = sl.getBlockState(p);
        if (!s.getCollisionShape(sl, p).isEmpty() && !s.is(Blocks.WATER)) {
            for (int up = 1; up <= 3; up++) {
                BlockPos a = p.above(up);
                if (sl.getBlockState(a).getCollisionShape(sl, a).isEmpty()
                        && sl.getBlockState(a.above()).getCollisionShape(sl, a.above()).isEmpty()) {
                    teleportTo(getX(), a.getY() + 0.02, getZ());
                    break;
                }
            }
        }
    }

    @Override
    public boolean onClimbable() {
        return (climbing && horizontalCollision) || super.onClimbable();
    }

    private void removeAllEffectsKeepInvisible() {
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
    }

    private void setSneaking(boolean b) {
        entityData.set(SNEAKING, b);
        setShiftKeyDown(b);
    }

    private boolean isLookedAt() {
        for (Player p : level().players()) {
            if (p.isSpectator()) continue;
            Vec3 to = getEyePosition().subtract(p.getEyePosition());
            double dist = to.length();
            if (dist > 75 || dist < 0.001) continue;
            double dot = p.getViewVector(1.0F).dot(to.normalize());
            if (dot > Math.cos(Math.toRadians(75)) && p.hasLineOfSight(this)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ puertas / ventanas
    private void updateDoorWindowTags(ServerLevel sl) {
        BlockPos b = blockPosition();
        BlockState below = sl.getBlockState(b.below());
        boolean onStation = below.is(Blocks.FURNACE) || below.is(Blocks.SMOKER) || below.getBlock() instanceof ChestBlock
                || below.is(Blocks.CRAFTING_TABLE) || below.getBlock() instanceof net.minecraft.world.level.block.BedBlock;
        boolean closedDoor = false, glass = false;
        if (!onStation) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockState s0 = sl.getBlockState(b.offset(dx, 0, dz));
                    if (s0.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                            && !s0.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) closedDoor = true;
                    if (isGlass(s0) || isGlass(sl.getBlockState(b.offset(dx, 1, dz)))) glass = true;
                }
            }
        }
        boolean outside = true;
        for (int dy = 2; dy <= 8; dy++) {
            BlockState a = sl.getBlockState(b.above(dy));
            if (!a.isAir() && !a.is(net.minecraft.tags.BlockTags.LEAVES)) {
                outside = false;
                break;
            }
        }
        if (closedDoor && outside) addTag("k_closed_door"); else removeTag("k_closed_door");
        if (glass && outside && !onStation) addTag("k_outside_window"); else removeTag("k_outside_window");
    }

    private static boolean isGlass(BlockState s) {
        // "glass" de Bedrock: cristal y paneles de cristal (normales y de colores); el cristal tintado no cuenta
        String path = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
        return !path.startsWith("tinted") && (path.endsWith("glass") || path.endsWith("glass_pane"));
    }

    private void evDoor() {
        if (has("k_closed_door")) {
            play("mob.sounddoor.say", 2.66F, 1.0F);
            swing(InteractionHand.MAIN_HAND);
        }
    }

    private void evWindow() {
        if (has("k_outside_window")) {
            play("mob.soundwindow.say", 0.666F * 3, 1.0F);
            swing(InteractionHand.MAIN_HAND);
        }
    }

    // ------------------------------------------------------------------ eventos de Bedrock
    private void clearModeState() {
        modeTicks = 0;
        goal = null;
        stayTicks = 0;
        setTarget(null);
        getNavigation().stop();
        entityData.set(RAISED, false);
        setVariant(0);
        ziener = false;
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.24);
        getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(9.0);
        getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(48.0);
    }

    private void refreshTierTags(ServerPlayer p) {
        removeTag("b_stranger");
        removeTag("b_watched");
        removeTag("b_familiar");
        removeTag("b_obsessed");
        if (p == null) return;
        switch (Bond.tier(p)) {
            case 0 -> addTag("b_stranger");
            case 1 -> addTag("b_watched");
            case 2 -> addTag("b_familiar");
            default -> addTag("b_obsessed");
        }
    }

    private Map<String, Integer> dialogueScores() {
        Map<String, Integer> m = new HashMap<>();
        if (!silenced()) {
            m.put("praat", r(1, 6));
            m.put("praatx", r(1, 6));
        }
        if (giftcd != null) m.put("giftcd", giftcd);
        return m;
    }

    private void giveTo(ServerPlayer p, ItemStack s) {
        if (p == null) return;
        if (!p.getInventory().add(s)) p.drop(s, false);
    }

    /** event "pathx": vuelve al estado base (acechar), invisible 2 s y se recoloca cerca de un jugador. */
    public void evPathx() {
        if (has("dag")) return;
        clearModeState();
        mode = Mode.STALKER;
        ziener = true;
        haastx = 0;
        hitcd = 0;
        setSneaking(false);
        sneakTicks = 0;
        if (!has("bypass")) addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 40, 0, false, false));
        for (String t : new String[] {"press", "pappa", "wijs", "loot", "focus", "flee", "dagen", "pyro", "psy", "boef", "pop",
                "pow", "popje", "bedtijd", "silent", "chat1", "chat2", "chat3", "chat4", "chat5", "chat6", "chat7", "chat7b", "chat8", "chatx", "chatgift"})
            removeTag(t);
        addTag("spawn");
        addTag("zien");
        addTag("dagje");
        ServerPlayer near = nearestServerPlayer();
        if (!has("bypass") && level() instanceof ServerLevel sl) spreadAroundRandomPlayer(sl);
        int spelen = r(1, 5);
        if (near != null) {
            Bond.add(near, 1);
        }
        refreshTierTags(near);
        if (has("b_obsessed") && !has("guardian_on")) evGuardianOn();
        if (!has("b_obsessed") && has("guardian_on")) evGuardianOff();
        if (spelen >= 4) addTag("pappa");
        if (spelen == 3 || spelen == 4) evSpeels();
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        cleanStash();
    }

    private void spreadAroundRandomPlayer(ServerLevel sl) {
        if (sl.players().isEmpty()) return;
        Player p = sl.players().get(R.nextInt(sl.players().size()));
        for (int i = 0; i < 12; i++) {
            double ang = R.nextDouble() * Math.PI * 2;
            double dist = 4 + R.nextDouble() * 6;
            int x = Mth.floor(p.getX() + Math.cos(ang) * dist);
            int z = Mth.floor(p.getZ() + Math.sin(ang) * dist);
            for (int dy = 6; dy >= -6; dy--) {
                BlockPos pos = new BlockPos(x, Mth.floor(p.getY()) + dy, z);
                if (sl.getBlockState(pos.below()).isSolid()
                        && sl.getBlockState(pos).getCollisionShape(sl, pos).isEmpty()
                        && sl.getBlockState(pos.above()).getCollisionShape(sl, pos.above()).isEmpty()
                        && sl.getFluidState(pos).isEmpty()) {
                    teleportTo(x + 0.5, pos.getY(), z + 0.5);
                    return;
                }
            }
        }
    }

    /** event "leave": cada 28 s mientras acecha. Tira el dado y decide la proxima accion. */
    public void evLeave() {
        modeTicks = 0;
        hitcd = 0;
        ServerPlayer near = nearestServerPlayer();
        if (near != null) Bond.add(near, 1);
        refreshTierTags(near);

        int window = r(1, 8), sneaker = r(1, 6), munt = r(1, 2), psy = r(1, 66);
        boolean wacht = !level().getEntitiesOfClass(ServerPlayer.class, getBoundingBox().inflate(48)).isEmpty();
        if (wacht) addTag("wacht"); else removeTag("wacht");

        boolean calm = !has("psy") && !has("pyro") && !has("pow");
        boolean doThief = false, doPath = false, doSneak = false;

        if (window == 6 && wacht) addTag("pop");
        if (window == 6 && !wacht) breakGlassAhead();
        if (window == 6 && psy >= 1 && psy <= 62 && !wacht && !has("psy") && !has("pyro") && !has("pow")
                && !has("b_familiar") && !has("b_obsessed")) doThief = true;
        if (window == 6 && psy >= 1 && psy <= 62 && wacht && !has("psy") && !has("pow")) doPath = true;

        // regalos (familiar / obsesionado), orden identico al de las ordenes de Bedrock
        int gift = r(1, 8);
        if (has("b_familiar")) {
            if (giftcd != null && giftcd >= 1) giftcd--;
            if (giftcd != null && giftcd == 0) {
                if (gift == 1) giveTo(near, new ItemStack(Items.BREAD, 3));
                if (gift == 2) giveTo(near, new ItemStack(Items.COOKED_CHICKEN, 2));
                if (gift == 3) giveTo(near, new ItemStack(Items.APPLE, 4));
                if (gift >= 1 && gift <= 3) giftcd = 8;
            }
        }
        int giftO = r(1, 5);
        if (has("b_obsessed") && giftcd != null && giftcd == 0) {
            if (giftO == 1) { giveTo(near, new ItemStack(Items.EMERALD, 1)); giveTo(near, new ItemStack(Items.GOLDEN_APPLE, 1)); }
            if (giftO == 2) { giveTo(near, new ItemStack(Items.DIAMOND, 1)); giveTo(near, new ItemStack(Items.COOKED_BEEF, 3)); }
            if (giftO == 3) { giveTo(near, new ItemStack(Items.ENDER_PEARL, 2)); giveTo(near, new ItemStack(Items.BREAD, 4)); }
        }

        // dialogos (con los scores sorteados de este evento)
        Map<String, Integer> sc = dialogueScores();
        sc.put("window", window);
        sc.put("gift", has("b_obsessed") ? giftO : gift);
        Dialogue.entityLines(this, "leave", sc);

        if (has("b_obsessed") && giftO >= 1 && giftO <= 3) giftcd = (giftcd == null ? 1 : giftcd + 1);
        if (giftcd != null && giftcd >= 5 && has("b_obsessed")) giftcd = 0;

        if (has("b_obsessed") && !has("guardian_on")) evGuardianOn();
        if (!has("b_obsessed") && has("guardian_on")) evGuardianOff();
        if (window >= 1 && window <= 2) {
            removeTag("chatstage");
            addTag("chatstage");
        }

        setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        if (sneaker >= 4 && sneaker <= 6) removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        if (sneaker == 3) doSneak = true;

        if (doThief) { evThief(); return; }
        if (doPath) { evPathx(); return; }
        if (guardianActive()) return;
        if (doSneak) evSneak();
    }

    private boolean guardianActive() {
        return mode == Mode.GUARDIAN;
    }

    private void breakGlassAhead() {
        if (!(level() instanceof ServerLevel sl)) return;
        Vec3 look = getLookAngle().multiply(1, 0, 1).normalize();
        BlockPos c = BlockPos.containing(getX() + look.x, getY() + 1, getZ() + look.z);
        boolean any = false;
        for (BlockPos p : BlockPos.betweenClosed(c.offset(-2, -2, -2), c.offset(2, 2, 2))) {
            BlockState s = sl.getBlockState(p);
            if (isGlass(s)) {
                sl.levelEvent(2001, p, Block.getId(s));
                sl.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
                any = true;
            }
        }
        if (any) sl.playSound(null, getX(), getY(), getZ(), SoundEvents.GLASS_BREAK, SoundSource.HOSTILE, 10.0F, 1.0F);
    }

    public void evSneak() {
        addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 160, 3, false, false));
        sneakTicks = 160;
        setSneaking(true);
    }

    public void evCrawl() {
        evSneak();
    }

    public void evSpeels() {
        clearModeState();
        mode = Mode.PLAY;
        ziener = true;
        int lol = r(1, 13);
        Map<String, Integer> sc = dialogueScores();
        sc.put("lol", lol);
        Dialogue.entityLines(this, "speels", sc);
        if (lol == 11 || lol == 7 || lol == 12) removeTag("wijs");
        if (lol == 13) evPathx();
    }

    /** Ladron: va a cofres cercanos, los abre y se lleva objetos. */
    public void evThief() {
        clearModeState();
        mode = Mode.THIEF;
        entityData.set(RAISED, false);
        setVariant(2);
        for (String t : new String[] {"stalker"}) removeTag(t);
        addTag("boef");
        Dialogue.entityLines(this, "thief", dialogueScores());
        addTag("chat2");
        goal = findChest();
    }

    private BlockPos findChest() {
        if (!(level() instanceof ServerLevel sl)) return null;
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        int cx = blockPosition().getX() >> 4, cz = blockPosition().getZ() >> 4;
        int rad = 88 >> 4;
        for (int dx = -rad; dx <= rad; dx++) {
            for (int dz = -rad; dz <= rad; dz++) {
                var chunk = sl.getChunkSource().getChunkNow(cx + dx, cz + dz);
                if (chunk == null) continue;
                for (var e : chunk.getBlockEntities().entrySet()) {
                    BlockPos bp = e.getKey();
                    if (!(sl.getBlockState(bp).getBlock() instanceof ChestBlock)) continue;
                    if (Math.abs(bp.getY() - getY()) > 36) continue;
                    double d = bp.distSqr(blockPosition());
                    if (d > 88.0 * 88.0) continue;
                    // seleccion "random" ponderada: se elige entre los cercanos al azar
                    if (best == null || R.nextInt(4) == 0 || d < bestD * 0.25) {
                        best = bp.immutable();
                        bestD = d;
                    }
                }
            }
        }
        return best;
    }

    private void tickThief(ServerLevel sl) {
        if (modeTicks >= 777 * 20) { evPathx(); return; }
        if (goal == null) {
            if (tickCount % 60 == 0) goal = findChest();
            return;
        }
        if (!(sl.getBlockState(goal).getBlock() instanceof ChestBlock)) { goal = null; return; }
        double d2 = distanceToSqr(goal.getX() + 0.5, goal.getY() + 0.5, goal.getZ() + 0.5);
        if (d2 <= 6.25) {
            if (stayTicks == 0) evChest();
            stayTicks++;
            getNavigation().stop();
            getLookControl().setLookAt(goal.getX() + 0.5, goal.getY() + 0.5, goal.getZ() + 0.5);
            if (stayTicks >= 50) { // stay_duration 2.5 s
                stayTicks = 0;
                evStealx(sl);
            }
        } else {
            stayTicks = 0;
        }
    }

    private void evChest() {
        if (goal != null) level().blockEvent(goal, level().getBlockState(goal).getBlock(), 1, 1);
        level().playSound(null, getX(), getY(), getZ(), SoundEvents.CHEST_OPEN, SoundSource.BLOCKS, 1.25F, 1.0F);
        swing(InteractionHand.MAIN_HAND);
    }

    private void evStealx(ServerLevel sl) {
        BlockState bs = sl.getBlockState(goal);
        if (bs.getBlock() instanceof ChestBlock cb) {
            level().blockEvent(goal, cb, 1, 0);
            level().playSound(null, getX(), getY(), getZ(), SoundEvents.CHEST_CLOSE, SoundSource.BLOCKS, 2.25F, 1.0F);
            Container c = ChestBlock.getContainer(cb, bs, sl, goal, true);
            if (c != null) {
                int takes = r(1, 3);
                boolean took = false;
                for (int i = 0; i < takes; i++) {
                    java.util.List<Integer> filled = new java.util.ArrayList<>();
                    for (int s = 0; s < c.getContainerSize(); s++) if (!c.getItem(s).isEmpty()) filled.add(s);
                    if (filled.isEmpty()) break;
                    int slot = filled.get(R.nextInt(filled.size()));
                    ItemStack st = c.getItem(slot);
                    int n = Math.min(16, st.getCount());
                    ItemStack moved = st.split(n);
                    ItemStack rest = inventory.addItem(moved);
                    if (!rest.isEmpty()) st.grow(rest.getCount());
                    c.setChanged();
                    took = true;
                }
                if (took) {
                    Map<String, Integer> sc = dialogueScores();
                    if (!has("chat4")) { Dialogue.entityLines(this, "minecraft:transport_items.start_take_succeed", sc); addTag("chat4"); }
                    final Map<String, Integer> sc2 = dialogueScores();
                    Scheduler.later(20, () -> { if (!has("chat5")) { Dialogue.entityLines(this, "minecraft:transport_items.start_place_succeed", sc2); addTag("chat5"); } });
                    Scheduler.later(40, () -> { if (!has("chat6")) { Dialogue.entityLines(this, "minecraft:transport_items.stop_interaction", dialogueScores()); addTag("chat6"); } });
                    addTag("base");
                }
            }
        }
        goal = findChest();
    }

    /** Pierde lo robado (cofre trampa oculto de Bedrock). */
    private void cleanStash() {
        if (LOSE_STOLEN_ITEMS_ON_DESPAWN && has("base")) {
            inventory.clearContent();
            removeTag("base");
        }
    }

    // ----- piro / face
    public void evPyro() {
        clearModeState();
        mode = Mode.PYRO;
        setVariant(3);
        for (String t : new String[] {"flee"}) removeTag(t);
        addTag("pyro");
        play("mob.knocker.scare", 20.0F, 0.444F);
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        Dialogue.entityLines(this, "pyro", dialogueScores());
        addTag("chat3");
        goal = findFlammable();
    }

    public void evFace() {
        clearModeState();
        mode = Mode.FACE;
        setVariant(3);
        removeTag("flee");
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        goal = findFlammable();
    }

    private BlockPos findFlammable() {
        if (!(level() instanceof ServerLevel sl)) return null;
        BlockPos o = blockPosition();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(o.offset(-18, -3, -18), o.offset(18, 3, 18))) {
            BlockState s = sl.getBlockState(p);
            if (s.is(net.minecraft.tags.BlockTags.LOGS) || s.is(net.minecraft.tags.BlockTags.LEAVES)
                    || s.is(Blocks.SHORT_GRASS) || s.getBlock() instanceof ChestBlock) {
                double d = p.distSqr(o);
                if (d < bd && R.nextInt(6) == 0 || best == null) {
                    best = p.immutable();
                    bd = d;
                }
            }
        }
        return best;
    }

    private void tickPyro(ServerLevel sl) {
        if (mode == Mode.PYRO && modeTicks >= 50 * 20) { evPathx(); return; }
        if (goal == null) {
            if (tickCount % 40 == 0) goal = findFlammable();
            return;
        }
        double d2 = distanceToSqr(goal.getX() + 0.5, goal.getY() + 0.5, goal.getZ() + 0.5);
        if (d2 <= 6.25) {
            if (stayTicks == 0) evBurn(sl);
            stayTicks++;
            if (stayTicks >= 25) { // stay_duration 1.25 s -> event rep / repx
                stayTicks = 0;
                goal = findFlammable();
            }
        } else {
            stayTicks = 0;
        }
    }

    private void evBurn(ServerLevel sl) {
        setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.FLINT_AND_STEEL));
        swing(InteractionHand.MAIN_HAND);
        sl.playSound(null, getX(), getY(), getZ(), SoundEvents.FLINTANDSTEEL_USE, SoundSource.HOSTILE, 10.0F, 1.0F);
        Vec3 look = getLookAngle().multiply(1, 0, 1).normalize();
        BlockPos fp = BlockPos.containing(getX() + look.x, getY() + 1, getZ() + look.z);
        BlockState st = sl.getBlockState(fp);
        if (st.isAir() || st.canBeReplaced()) sl.setBlockAndUpdate(fp, Blocks.FIRE.defaultBlockState());
        else if (goal != null) {
            BlockPos up = goal.above();
            if (sl.getBlockState(up).isAir()) sl.setBlockAndUpdate(up, Blocks.FIRE.defaultBlockState());
        }
    }

    // ----- psy / rush
    public void evPsy() {
        clearModeState();
        mode = Mode.PSY;
        setVariant(4);
        removeTag("flee");
        addTag("psy");
        addTag("dagen");
        play("mob.knocker.scare", 20.0F, 0.222F);
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
    }

    public void evFacex() {
        evPsy();
    }

    /** event "rush": se vuelve hostil contra el jugador. */
    public void evRush() {
        if (mode == Mode.GUARDIAN || mode == Mode.FOLLOW || mode == Mode.GUARD) return;
        clearModeState();
        mode = Mode.RUSH;
        setVariant(1);
        entityData.set(RAISED, true);
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.30);
        for (String t : new String[] {"stalker", "flee"}) removeTag(t);
        int dash = r(1, 8);
        ServerPlayer near = nearestServerPlayer();
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        if (!has("boef")) setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
        if (dash == 7 && near != null) {
            Vec3 f = near.getLookAngle().multiply(1, 0, 1).normalize();
            teleportTo(near.getX() + f.x, near.getY() + 0.5, near.getZ() + f.z);
            lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, near.getEyePosition());
            if (!has("yell")) play("mob.knocker.scare", 4.0F, 1.0F);
        }
        Map<String, Integer> sc = dialogueScores();
        sc.put("dash", dash);
        Dialogue.entityLines(this, "rush", sc);
        if (dash == 7 && !has("yell")) addTag("yell");
        addTag("pow");
        addTag("chat7");
        addTag("chat7b");
        addTag("focus");
        addTag("silent");
        if (near != null) Bond.add(near, -5);
    }

    private void tickAngry(ServerLevel sl) {
        // evento "tick" del grupo angry (cada tick)
        int tick = r(1, 111);
        int kan = r(1, 1111);
        if (tick == 11 && has("pyro")) { evFace(); return; }
        if (tick == 11 && has("psy")) { evFacex(); return; }
        // dano por contacto: 5 de magia a jugadores a menos de 1 bloque (sin tag "friend")
        for (ServerPlayer p : sl.getEntitiesOfClass(ServerPlayer.class, getBoundingBox().inflate(1.0))) {
            if (!p.getTags().contains("friend") && !p.isSpectator() && !p.isCreative()) {
                p.hurt(sl.damageSources().indirectMagic(this, this), 5.0F);
            }
        }
        for (ServerPlayer p : sl.getEntitiesOfClass(ServerPlayer.class, getBoundingBox().inflate(16))) {
            if (p.getTags().contains("friend")) addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 40, 255, false, false));
        }
        for (ServerPlayer p : sl.getEntitiesOfClass(ServerPlayer.class, getBoundingBox().inflate(2))) {
            if (p.getTags().contains("friend")) { evDespawn(); return; }
        }
        tickx++;
        if (tickx == 222 || tickx == 444 || tickx == 666 || tickx == 888) breakFront(sl);
        if (tickx == 1000 && tick >= 11 && tick <= 66) {
            BlockPos fp = BlockPos.containing(getEyePosition().add(getLookAngle()));
            if (sl.getBlockState(fp).isAir()) sl.setBlockAndUpdate(fp, Blocks.FIRE.defaultBlockState());
        }
        if (tickx >= 1111) { evDespawn(); return; }
        if (kan == 13) setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
        if (kan >= 1 && kan <= 8 && (has("psy") || has("loot"))) setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);

        // objetivo: jugador mas cercano (salvo que sea pacifista)
        if (!has("k_pacifist_on")) {
            LivingEntity t = getTarget();
            if (t == null || !t.isAlive()) {
                Player p = sl.getNearestPlayer(getX(), getY(), getZ(), 100, EntitySelector.NO_CREATIVE_OR_SPECTATOR);
                if (p != null) setTarget(p);
                else if (mode == Mode.RUSH && tickCount % 200 == 0) evCalm();
            }
        } else {
            setTarget(null);
        }
    }

    private void breakFront(ServerLevel sl) {
        BlockPos fp = BlockPos.containing(getEyePosition().add(getLookAngle()));
        BlockState s = sl.getBlockState(fp);
        if (!s.isAir() && s.getDestroySpeed(sl, fp) >= 0) sl.destroyBlock(fp, true, this);
    }

    public void evCalm() {
        removeTag("focus");
        removeTag("pow");
        entityData.set(RAISED, false);
        setTarget(null);
        if (has("b_obsessed") && !has("guardian_on")) evGuardianOn();
        evPathx();
    }

    /** event "hit": un jugador golpea al Knocker. */
    public void evHit(ServerPlayer p) {
        int hit = r(1, 13);
        hitcd++;
        if (hit == 2) addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 160, 2, false, false));
        if (hit == 4) addEffect(new MobEffectInstance(MobEffects.JUMP, 160, 2, false, false));
        if (hit == 5) addEffect(new MobEffectInstance(MobEffects.REGENERATION, 60, 1, false, false));
        if (hit == 6) {
            Vec3 f = p.getLookAngle().multiply(1, 0, 1).normalize();
            teleportTo(p.getX() - f.x, p.getY(), p.getZ() - f.z);
            lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, p.getEyePosition());
        }
        if (hit >= 7 && hit <= 10) evSneak();
        if (hitcd == 1 && !has("b_obsessed")) Bond.add(p, -8);
        refreshTierTags(p);
        if (hitcd == 1 && !has("k_pacifist_on") && mode != Mode.GUARDIAN && mode != Mode.FOLLOW && mode != Mode.GUARD) evRush();
    }

    // ----- dia / noche / cama
    public void evDag() {
        clearModeState();
        mode = Mode.BED;
        setVariant(2);
        addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, MobEffectInstance.INFINITE_DURATION, 0, false, false));
        addTag("dag");
        addTag("pop");
        addTag("bedtijd");
        addTag("dagen");
        goal = findBed();
    }

    private BlockPos findBed() {
        if (!(level() instanceof ServerLevel sl)) return null;
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        int cx = blockPosition().getX() >> 4, cz = blockPosition().getZ() >> 4;
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                var chunk = sl.getChunkSource().getChunkNow(cx + dx, cz + dz);
                if (chunk == null) continue;
                for (var e : chunk.getBlockEntities().entrySet()) {
                    BlockPos bp = e.getKey();
                    if (!(sl.getBlockState(bp).getBlock() instanceof net.minecraft.world.level.block.BedBlock)) continue;
                    double d = bp.distSqr(blockPosition());
                    if (d < bd && d <= 88.0 * 88.0) { bd = d; best = bp.immutable(); }
                }
            }
        }
        return best;
    }

    private void tickBed(ServerLevel sl) {
        if (modeTicks >= 300 * 20) { evDespawn(); return; }
        if (goal == null) {
            if (tickCount % 60 == 0) goal = findBed();
            return;
        }
        if (distanceToSqr(goal.getX() + 0.5, goal.getY() + 0.5, goal.getZ() + 0.5) <= 6.25) evSleeping();
    }

    public void evSleeping() {
        clearModeState();
        mode = Mode.SLEEP;
        ziener = true;
        addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, MobEffectInstance.INFINITE_DURATION, 0, false, false));
        addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 660, 255, false, false));
        addTag("zien");
        addTag("popje");
    }

    /** event "morgen"/despertar: sale ladron por la manana. */
    public void evMorgen() {
        evThief();
        removeEffect(MobEffects.INVISIBILITY);
        removeTag("dagen");
        removeTag("pop");
        removeTag("bedtijd");
        addTag("zien");
        addTag("popje");
    }

    public void evDespawn() {
        cleanStash();
        // event "despawn" borra los cofres ocultos; "despawnx" activa instant_despawn
        discard();
    }

    // ----- guardian / seguimiento
    public void evGuardianOn() {
        if (mode == Mode.FOLLOW || mode == Mode.WAIT || mode == Mode.LIE || mode == Mode.DANCE) return;
        clearModeState();
        mode = Mode.GUARDIAN;
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.36);
        getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(14.0);
        getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(24.0);
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
        addTag("guardian_on");
        addTag("pop");
        removeTag("flee");
    }

    public void evGuardianOff() {
        if (mode == Mode.GUARDIAN) {
            clearModeState();
            mode = Mode.STALKER;
            ziener = true;
        }
        setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        removeTag("guardian_on");
        removeTag("pop");
    }

    private void tickGuardian(ServerLevel sl) {
        if (tickCount % 4 != 0) return;
        LivingEntity t = getTarget();
        if (t != null && t.isAlive()) return;
        for (Mob m : sl.getEntitiesOfClass(Mob.class, getBoundingBox().inflate(20))) {
            if (m instanceof Enemy && !(m instanceof KnockerEntity) && !(m instanceof net.minecraft.world.entity.monster.Creeper && false)
                    && hasLineOfSight(m)) {
                setTarget(m);
                return;
            }
        }
        // sin amenazas cerca: mantente cerca del jugador mas proximo
        ServerPlayer p = nearestServerPlayer();
        if (p != null && distanceToSqr(p) > 36) getNavigation().moveTo(p, 1.35);
    }

    /** Seguir (y opcionalmente proteger) a un jugador. */
    public void startFollow(ServerPlayer p, boolean guard) {
        clearModeState();
        mode = guard ? Mode.GUARD : Mode.FOLLOW;
        followUuid = p.getUUID();
        getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(32.0);
        getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(guard ? 14.0 : 9.0);
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        removeEffect(MobEffects.INVISIBILITY);
        if (guard) setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
        else setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    public void stopFollow() {
        followUuid = null;
        clearModeState();
        mode = Mode.STALKER;
        ziener = true;
        setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    public boolean isFollowing(ServerPlayer p) {
        return (mode == Mode.FOLLOW || mode == Mode.GUARD) && p.getUUID().equals(followUuid);
    }

    public boolean isGuarding() {
        return mode == Mode.GUARD;
    }

    private void tickFollow(ServerLevel sl) {
        ServerPlayer p = followUuid == null ? null : sl.getServer().getPlayerList().getPlayer(followUuid);
        if (p == null || p.level() != level()) return;
        double d = distanceTo(p);
        // modo guardia: ataca monstruos cercanos
        if (mode == Mode.GUARD && tickCount % 4 == 0) {
            LivingEntity t = getTarget();
            if (t == null || !t.isAlive()) {
                for (Mob m : sl.getEntitiesOfClass(Mob.class, getBoundingBox().inflate(10))) {
                    if (m instanceof Enemy && !(m instanceof KnockerEntity) && hasLineOfSight(m)) {
                        setTarget(m);
                        break;
                    }
                }
            }
        }
        if (getTarget() != null && getTarget().isAlive()) return;
        boolean sprint = d > 8 || p.isSprinting();
        if (sprint != followSprint) {
            followSprint = sprint;
            getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(sprint ? 0.36 : 0.25);
        }
        if (d > 2.4) getNavigation().moveTo(p, sprint ? 1.45 : 1.04);
        else if (d < 1.8) getNavigation().stop();
        getLookControl().setLookAt(p, 12, 12);
    }

    // ----- tareas (ver com.knocker.task.Tasks)
    public void enterTask() {
        clearModeState();
        mode = Mode.TASK;
        removeEffect(MobEffects.INVISIBILITY);
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
    }

    public void endTask() {
        setNoAi(false);
        setInvisible(false);
        setInvulnerable(false);
        removeEffect(MobEffects.INVISIBILITY);
        setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        clearModeState();
        mode = Mode.STALKER;
        ziener = true;
    }

    public boolean inTask() {
        return mode == Mode.TASK;
    }

    // ----- espera / baile / cama (acciones del menu)
    public void startWait() {
        clearModeState();
        mode = Mode.WAIT;
        removeEffect(MobEffects.INVISIBILITY);
        getNavigation().stop();
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, MobEffectInstance.INFINITE_DURATION, 255, false, false));
    }

    public void endWait() {
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        clearModeState();
        mode = Mode.STALKER;
        ziener = true;
    }

    public boolean isWaiting() {
        return mode == Mode.WAIT;
    }

    public void startDance() {
        clearModeState();
        mode = Mode.DANCE;
        danceTicks = 0;
        removeEffect(MobEffects.INVISIBILITY);
        play("mob.knocker.dance_music", 3.0F, 1.0F);
    }

    private void tickDance(ServerLevel sl) {
        danceTicks++;
        entityData.set(RAISED, true);
        setYRot(getYRot() + 18);
        yBodyRot = getYRot();
        if (danceTicks % 14 == 0 && onGround()) jumpFromGround();
        if (danceTicks > 20 * 14) {
            entityData.set(RAISED, false);
            clearModeState();
            mode = Mode.STALKER;
            ziener = true;
        }
    }

    public void doHandClap() {
        play("mob.knocker.hand_clap", 3.0F, 1.0F);
        swing(InteractionHand.MAIN_HAND);
    }

    public void startRunToBed() {
        goal = findBed();
        if (goal == null) return;
        clearModeState();
        mode = Mode.RUN_TO_BED;
        goal = findBed();
        removeEffect(MobEffects.INVISIBILITY);
    }

    private void tickRunToBed(ServerLevel sl) {
        if (goal == null) { stopFollow(); return; }
        if (distanceToSqr(goal.getX() + 0.5, goal.getY() + 0.5, goal.getZ() + 0.5) <= 4.0) {
            mode = Mode.LIE;
            entityData.set(LIE_POSE, 1);
            teleportTo(goal.getX() + 0.5, goal.getY() + 0.6, goal.getZ() + 0.5);
            getNavigation().stop();
            play("mob.knocker.bed_claps", 3.0F, 1.0F);
            addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, MobEffectInstance.INFINITE_DURATION, 255, false, false));
        }
    }

    public void standUp() {
        entityData.set(LIE_POSE, 0);
        removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        clearModeState();
        mode = Mode.STALKER;
        ziener = true;
    }

    public void evShyCrouch() {
        evSneak();
        sneakTicks = 60;
    }

    /** Llamar al Knocker junto al jugador. */
    public void comeTo(ServerPlayer p) {
        if (mode == Mode.LIE) standUp();
        teleportTo(p.getX() + 2, p.getY(), p.getZ() + 2);
    }

    // ------------------------------------------------------------------ guardado
    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putString("KMode", mode.name());
        tag.putInt("KModeTicks", modeTicks);
        tag.putInt("KTickx", tickx);
        tag.putInt("KHaastx", haastx);
        tag.putInt("KVariant", getVariant());
        if (giftcd != null) tag.putInt("KGiftcd", giftcd);
        tag.putBoolean("KZiener", ziener);
        if (followUuid != null) tag.putUUID("KFollow", followUuid);
        tag.put("KInventory", inventory.createTag(registryAccess()));
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        try {
            mode = Mode.valueOf(tag.getString("KMode"));
        } catch (Exception e) {
            mode = Mode.STALKER;
        }
        modeTicks = tag.getInt("KModeTicks");
        tickx = tag.getInt("KTickx");
        haastx = tag.getInt("KHaastx");
        setVariant(tag.getInt("KVariant"));
        giftcd = tag.contains("KGiftcd") ? tag.getInt("KGiftcd") : null;
        ziener = !tag.contains("KZiener") || tag.getBoolean("KZiener");
        followUuid = tag.hasUUID("KFollow") ? tag.getUUID("KFollow") : null;
        if (tag.contains("KInventory")) inventory.fromTag(tag.getList("KInventory", 10), registryAccess());
    }

    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean recentlyHit) {
        // loot_tables/empty.json: no suelta nada
    }
}
