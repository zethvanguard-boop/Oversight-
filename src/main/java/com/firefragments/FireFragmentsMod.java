package com.firefragments;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.FireballEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.*;

public class FireFragmentsMod implements ModInitializer {
    public static final String MOD_ID = "firefragments";
    public static final Identifier CYCLE_PACKET = new Identifier(MOD_ID, "cycle_ability");
    public static final Identifier CAST_PACKET = new Identifier(MOD_ID, "cast_ability");

    // Player state tracking
    public static final Set<UUID> FUSED_PLAYERS = new HashSet<>();
    public static final Map<UUID, Integer> SELECTED_ABILITY = new HashMap<>();
    public static final Map<UUID, Integer> FUSION_ANIM_TICKS = new HashMap<>();
    public static final Map<UUID, Boolean> TRANSFORMED = new HashMap<>();
    public static final Map<UUID, long[]> COOLDOWNS = new HashMap<>(); // [0]=Transform, [1]=Meteor, [2]=Beam

    private static final String[] ABILITY_NAMES = {
        "§6[1] Fire Transformation & Flight",
        "§c[2] Meteor Strike",
        "§e[3] Fire Beam"
    };

    // Custom small floating Fire Fragment item
    public static final Item FIRE_FRAGMENT = new Item(new FabricItemSettings().maxCount(1)) {
        @Override
        public TypedActionResult<ItemStack> use(World world, net.minecraft.entity.player.PlayerEntity user, Hand hand) {
            ItemStack stack = user.getStackInHand(hand);
            if (!world.isClient && user instanceof ServerPlayerEntity player) {
                if (!FUSED_PLAYERS.contains(player.getUuid())) {
                    FUSED_PLAYERS.add(player.getUuid());
                    SELECTED_ABILITY.put(player.getUuid(), 0);
                    FUSION_ANIM_TICKS.put(player.getUuid(), 40); // 2-second spiral fusion animation
                    stack.decrement(1);
                    world.playSound(null, player.getBlockPos(), SoundEvents.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, 1.0f, 1.4f);
                    player.sendMessage(Text.literal("§6§lFire Fragment Fused! §ePress Left Alt to switch abilities, Right Click to cast."), true);
                }
            }
            return TypedActionResult.success(stack);
        }
    };

    @Override
    public void onInitialize() {
        Registry.register(Registries.ITEM, new Identifier(MOD_ID, "fire_fragment"), FIRE_FRAGMENT);

        // Left Alt packet -> Switch selected ability
        ServerPlayNetworking.registerGlobalReceiver(CYCLE_PACKET, (server, player, handler, buf, responseSender) -> {
            server.execute(() -> {
                if (!FUSED_PLAYERS.contains(player.getUuid())) return;
                int next = (SELECTED_ABILITY.getOrDefault(player.getUuid(), 0) + 1) % 3;
                SELECTED_ABILITY.put(player.getUuid(), next);
                player.sendMessage(Text.literal("Selected: " + ABILITY_NAMES[next]), true);
                player.getWorld().playSound(null, player.getBlockPos(), SoundEvents.UI_BUTTON_CLICK.value(), SoundCategory.PLAYERS, 0.6f, 1.5f);
            });
        });

        // Right Click packet -> Unleash selected ability (5s cooldown)
        ServerPlayNetworking.registerGlobalReceiver(CAST_PACKET, (server, player, handler, buf, responseSender) -> {
            server.execute(() -> castAbility(player));
        });

        // Also allow empty-hand right click directly on server
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (!world.isClient && hand == Hand.MAIN_HAND && player.getMainHandStack().isEmpty() && FUSED_PLAYERS.contains(player.getUuid())) {
                castAbility((ServerPlayerEntity) player);
                return TypedActionResult.success(ItemStack.EMPTY);
            }
            return TypedActionResult.pass(player.getStackInHand(hand));
        });

        // Tick loop for Fusion spiral animation & Fire Transformation aura/flight
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                UUID id = player.getUuid();
                ServerWorld world = player.getServerWorld();

                // 1. Fusion Spiral Animation
                if (FUSION_ANIM_TICKS.containsKey(id)) {
                    int ticks = FUSION_ANIM_TICKS.get(id);
                    if (ticks > 0) {
                        double angle = (40 - ticks) * 0.6;
                        double radius = ticks * 0.04;
                        double x = player.getX() + Math.cos(angle) * radius;
                        double y = player.getY() + (40 - ticks) * 0.05;
                        double z = player.getZ() + Math.sin(angle) * radius;
                        world.spawnParticles(ParticleTypes.FLAME, x, y, z, 4, 0.05, 0.05, 0.05, 0.02);
                        world.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME, x, y, z, 2, 0.05, 0.05, 0.05, 0.01);
                        FUSION_ANIM_TICKS.put(id, ticks - 1);
                    } else {
                        FUSION_ANIM_TICKS.remove(id);
                    }
                }

                // 2. Fire Transformation & Fire Flight Particles
                if (TRANSFORMED.getOrDefault(id, false)) {
                    player.addStatusEffect(new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, 40, 0, false, false));
                    player.getAbilities().allowFlying = true;
                    player.sendAbilitiesUpdate();
                    world.spawnParticles(ParticleTypes.FLAME, player.getX(), player.getY() + 1.0, player.getZ(), 8, 0.35, 0.6, 0.35, 0.03);
                    if (player.getAbilities().flying) {
                        Vec3d back = player.getRotationVector().multiply(-0.6);
                        world.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, player.getX() + back.x, player.getY() + 0.5, player.getZ() + back.z, 2, 0.1, 0.1, 0.1, 0.01);
                    }
                }
            }
        });
    }

    private void castAbility(ServerPlayerEntity player) {
        UUID id = player.getUuid();
        if (!FUSED_PLAYERS.contains(id)) return;

        int ability = SELECTED_ABILITY.getOrDefault(id, 0);
        long now = player.getWorld().getTime();
        long[] cds = COOLDOWNS.computeIfAbsent(id, k -> new long[3]);

        // 5-second cooldown (100 ticks)
        if (now  e != player)) {
                    entity.setOnFireFor(5);
