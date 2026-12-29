package top.csituka.sparkle_craft.client.mixin;

import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(EntityRenderer.class)
public interface PortalEntityLightInvoker {
    @Invoker("getBlockLight")
    int sparkleCraft$getBlockLight(Entity entity, BlockPos pos);

    @Invoker("getSkyLight")
    int sparkleCraft$getSkyLight(Entity entity, BlockPos pos);
}
