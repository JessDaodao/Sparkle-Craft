package top.csituka.sparkle_craft.client.render;

import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;
import top.csituka.sparkle_craft.block.ModBlocks;
import top.csituka.sparkle_craft.block.custom.ManaPipeBlock;
import top.csituka.sparkle_craft.block.entity.ManaPipeBlockEntity;
import top.csituka.sparkle_craft.block.entity.ManaTankBlockEntity;

public class ManaPipeBlockEntityRenderer implements BlockEntityRenderer<ManaPipeBlockEntity> {

    private static final Direction[] SIDES = Direction.values();

    public ManaPipeBlockEntityRenderer(BlockEntityRendererFactory.Context context) {
    }

    @Override
    public void render(ManaPipeBlockEntity pipe, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider vertexConsumers, int light, int overlay) {
        World world = pipe.getWorld();
        BlockState state = pipe.getCachedState();
        if (world == null || !state.isOf(ModBlocks.MANA_PIPE)
                || (!state.get(ManaPipeBlock.HAS_MANA) && !pipe.hasFlow())) {
            return;
        }

        ManaRenderHelper renderer = ManaRenderHelper.pipe(vertexConsumers, matrices.peek(), overlay,
                pipe.getPos(), world.getTime(), tickDelta);
        Direction.Axis axis = null;
        Direction flow = null;
        boolean junction = false;
        int arms = 0;
        for (Direction side : SIDES) {
            if (!hasFluidOnSide(pipe, side)) {
                continue;
            }
            arms |= 1 << side.getId();
            Direction motion = pipe.getFlowDirection(side);
            renderer.renderArm(side, !hasManaContinuation(world, pipe.getPos(), side), motion);
            if (axis != null && axis != side.getAxis()) {
                junction = true;
            }
            axis = side.getAxis();
            if (motion != null) {
                junction |= flow != null && motion != flow;
                flow = motion;
            }
        }
        for (Direction face : SIDES) {
            if ((arms & (1 << face.getId())) == 0) {
                renderer.renderCoreFace(face, junction ? null : axis, flow);
            }
        }
    }

    static boolean hasFluidOnSide(ManaPipeBlockEntity pipe, Direction side) {
        BlockState state = pipe.getCachedState();
        return state.isOf(ModBlocks.MANA_PIPE) && state.get(ManaPipeBlock.getConnectionProperty(side))
                && (state.get(ManaPipeBlock.HAS_MANA) || pipe.getFlowDirection(side) != null);
    }

    private static boolean hasManaContinuation(World world, BlockPos pos, Direction side) {
        BlockPos neighborPos = pos.offset(side);
        BlockEntity neighbor = world.getBlockEntity(neighborPos);
        return world.getBlockState(neighborPos).isOf(ModBlocks.CRYSTAL_MANA_EXTRACTOR)
                || (neighbor instanceof ManaPipeBlockEntity pipe && hasFluidOnSide(pipe, side.getOpposite()))
                || (neighbor instanceof ManaTankBlockEntity tank && tank.getMana() > 0);
    }
}
