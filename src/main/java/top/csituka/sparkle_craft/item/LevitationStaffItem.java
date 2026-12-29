package top.csituka.sparkle_craft.item;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.item.TooltipContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class LevitationStaffItem extends Item {
    private static final String LIFTED_BLOCK = "sparkle-craft:levitating";
    private static final double HOLD_DISTANCE = 3.0;
    private static final double MAX_SPEED = 0.6;
    private static final int EXTRACTION_TICKS = 3;
    private final Map<ServerPlayerEntity, Entity> targets = new HashMap<>();

    public LevitationStaffItem(Settings settings) {
        super(settings);
    }

    public void registerEvents() {
        UseBlockCallback.EVENT.register(this::liftBlock);
        UseEntityCallback.EVENT.register(this::liftMob);
        ServerTickEvents.START_SERVER_TICK.register(server ->
                targets.entrySet().removeIf(entry -> !hold(entry.getKey(), entry.getValue())));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            targets.values().forEach(LevitationStaffItem::release);
            targets.clear();
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof FallingBlockEntity && entity.getCommandTags().contains(LIFTED_BLOCK)) {
                release(entity);
            }
        });
    }

    @Override
    public int getMaxUseTime(ItemStack stack) {
        return 72000;
    }

    @Override
    public void appendTooltip(ItemStack stack, World world, List<Text> tooltip, TooltipContext context) {
        tooltip.add(Text.translatable("tooltip.sparkle-craft.levitation_staff", Text.keybind("key.use"))
                .formatted(Formatting.LIGHT_PURPLE));
        tooltip.add(Text.translatable("tooltip.sparkle-craft.levitation_staff.move").formatted(Formatting.GRAY));
    }

    private boolean canUse(PlayerEntity player, Hand hand) {
        return player.getStackInHand(hand).isOf(this) && player.isAlive() && !player.isSpectator()
                && !player.isUsingItem() && !player.getItemCooldownManager().isCoolingDown(this);
    }

    private ActionResult liftMob(PlayerEntity player, World world, Hand hand, Entity entity, EntityHitResult hit) {
        if (!canUse(player, hand) || !(entity instanceof MobEntity mob) || !mob.isAlive()
                || mob.hasVehicle() || mob.hasPassengers()) {
            return ActionResult.PASS;
        }
        if (player instanceof ServerPlayerEntity serverPlayer) {
            if (targets.containsValue(mob) || player.squaredDistanceTo(mob) > 36 || !player.canSee(mob)) {
                return ActionResult.FAIL;
            }
            start(serverPlayer, mob);
        }
        player.setCurrentHand(hand);
        return ActionResult.success(world.isClient);
    }

    private ActionResult liftBlock(PlayerEntity player, World world, Hand hand, BlockHitResult hit) {
        if (!canUse(player, hand) || !player.canModifyBlocks()) {
            return ActionResult.PASS;
        }
        BlockPos pos = hit.getBlockPos();
        BlockState state = world.getBlockState(pos);
        if (!canLift(world, pos, state)) {
            return ActionResult.PASS;
        }
        if (player instanceof ServerPlayerEntity serverPlayer) {
            if (!world.canPlayerModifyAt(player, pos) || !canReach(player, hit)
                    || !PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(world, player, pos, state, null)
                    || world.getBlockState(pos) != state) {
                return ActionResult.FAIL;
            }
            FallingBlockEntity block = extractBlock(serverPlayer.getServerWorld(), hit, state);
            if (block == null) {
                return ActionResult.FAIL;
            }
            start(serverPlayer, block);
        }
        player.setCurrentHand(hand);
        return ActionResult.success(world.isClient);
    }

    private static boolean canLift(World world, BlockPos pos, BlockState state) {
        return !state.isAir() && !state.isLiquid() && state.getHardness(world, pos) >= 0
                && !state.isIn(BlockTags.PORTALS) && state.getBlock().asItem() != Items.AIR && !state.hasBlockEntity()
                && !state.contains(Properties.DOUBLE_BLOCK_HALF) && !state.contains(Properties.BED_PART)
                && !state.isOf(Blocks.PISTON_HEAD) && !state.getOrEmpty(Properties.EXTENDED).orElse(false);
    }

    private static boolean canReach(PlayerEntity player, BlockHitResult hit) {
        Vec3d eye = player.getEyePos();
        if (!eye.isInRange(hit.getPos(), 6.0)) {
            return false;
        }
        BlockHitResult first = player.getWorld().raycast(new RaycastContext(eye, hit.getPos(),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
        return first.getType() == HitResult.Type.MISS || first.getBlockPos().equals(hit.getBlockPos());
    }

    private static FallingBlockEntity extractBlock(ServerWorld world, BlockHitResult hit, BlockState state) {
        BlockPos pos = hit.getBlockPos();
        FallingBlockEntity block = FallingBlockEntity.spawnFromBlock(world, pos, state);
        if (world.getBlockState(pos) == state) {
            block.discard();
            return null;
        }
        if (world.getEntity(block.getUuid()) != block) {
            if (world.getBlockState(pos) == state.getFluidState().getBlockState()) {
                world.setBlockState(pos, state);
            }
            return null;
        }
        block.addCommandTag(LIFTED_BLOCK);
        block.setNoGravity(true);
        block.setVelocity(Vec3d.of(hit.getSide().getVector()).multiply(0.4));
        return block;
    }

    private void start(ServerPlayerEntity player, Entity target) {
        Entity previous = targets.put(player, target);
        if (previous != null) {
            release(previous);
        }
        target.playSound(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.4f);
    }

    private boolean hold(ServerPlayerEntity player, Entity target) {
        ServerWorld world = player.getServerWorld();
        ItemStack staff = player.getActiveItem();
        if (player.isDisconnected() || !player.isAlive() || player.isSpectator() || !player.isUsingItem()
                || !staff.isOf(this) || player.getStackInHand(player.getActiveHand()) != staff
                || !target.isAlive() || target.getWorld() != world || target.hasVehicle() || target.hasPassengers()
                || player.squaredDistanceTo(target) > 64) {
            release(target);
            return false;
        }

        Vec3d velocity = followVelocity(player, target);
        if (target instanceof FallingBlockEntity block) {
            block.timeFalling = 0;
            if (velocity.y < 0 && !world.isSpaceEmpty(block, block.getBoundingBox().offset(0, velocity.y - 0.05, 0))) {
                velocity = new Vec3d(velocity.x, 0, velocity.z);
            }
            BlockPos next = BlockPos.ofFloored(block.getPos().add(velocity));
            if (!player.canModifyBlocks() || !world.canPlayerModifyAt(player, next)) {
                release(block);
                return false;
            }
        } else if (target instanceof MobEntity mob) {
            mob.getNavigation().stop();
        }
        target.fallDistance = 0;
        target.setVelocity(velocity);
        target.velocityDirty = true;
        if (player.age % 3 == 0) {
            Vec3d center = target.getBoundingBox().getCenter();
            world.spawnParticles(ParticleTypes.REVERSE_PORTAL, center.x, center.y, center.z,
                    3, target.getWidth() * 0.45, target.getHeight() * 0.45, target.getWidth() * 0.45, 0.015);
        }
        return true;
    }

    private static Vec3d followVelocity(PlayerEntity player, Entity target) {
        if (target instanceof FallingBlockEntity && target.age < EXTRACTION_TICKS) {
            return target.getVelocity();
        }
        Vec3d direction = Vec3d.fromPolar(Math.min(60, player.getPitch()), player.getYaw());
        Vec3d aim = player.getEyePos().add(direction.multiply(HOLD_DISTANCE));
        double height = Math.max(aim.y, player.getY() + target.getHeight() / 2.0 + 0.5);
        Vec3d velocity = new Vec3d(aim.x, height, aim.z).subtract(target.getBoundingBox().getCenter()).multiply(0.35);
        return velocity.lengthSquared() > MAX_SPEED * MAX_SPEED ? velocity.normalize().multiply(MAX_SPEED) : velocity;
    }

    @Override
    public void onStoppedUsing(ItemStack stack, World world, LivingEntity user, int remainingUseTicks) {
        if (user instanceof ServerPlayerEntity player) {
            Entity target = targets.remove(player);
            if (target != null) {
                release(target);
            }
        }
    }

    private static void release(Entity target) {
        if (target instanceof FallingBlockEntity block) {
            block.removeScoreboardTag(LIFTED_BLOCK);
            block.setNoGravity(false);
        }
        target.setVelocity(Vec3d.ZERO);
        target.velocityDirty = true;
        target.fallDistance = 0;
    }
}
